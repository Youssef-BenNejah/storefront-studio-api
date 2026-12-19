package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.export.ExportDtos.ExportRequest;
import com.attia.advanced_auth_api.export.ExportDtos.ExportStarted;
import com.attia.advanced_auth_api.export.ExportDtos.ExportView;
import com.attia.advanced_auth_api.media.MediaStorage;
import com.attia.advanced_auth_api.provisioning.JobDispatcher;
import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.provisioning.JobService.StepDef;
import com.attia.advanced_auth_api.provisioning.ProvisioningProperties;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AppSecrets;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;

/** I-05 … I-09: the sanitised config, the ZIP build job and its signed, expiring download. */
@Service
public class ExportService {
	private static final Logger log = LoggerFactory.getLogger(ExportService.class);
	static final String TOKEN_LABEL = "export-download";

	private final StoreAccessService access;
	private final ExportRepository exports;
	private final ExportConfigBuilder configBuilder;
	private final JobService jobs;
	private final JobDispatcher dispatcher;
	private final MediaStorage storage;
	private final AppSecrets secrets;
	private final AuditService audit;
	private final ProvisioningProperties props;

	public ExportService(StoreAccessService access, ExportRepository exports, ExportConfigBuilder configBuilder,
			JobService jobs, JobDispatcher dispatcher, MediaStorage storage, AppSecrets secrets, AuditService audit,
			ProvisioningProperties props) {
		this.access = access;
		this.exports = exports;
		this.configBuilder = configBuilder;
		this.jobs = jobs;
		this.dispatcher = dispatcher;
		this.storage = storage;
		this.secrets = secrets;
		this.audit = audit;
		this.props = props;
	}

	/** I-05. */
	public ObjectNode config(String storeId, String userId, boolean includeOrders) {
		StoreDocument store = access.require(storeId, userId, StoreRole.MANAGER).store();
		return configBuilder.build(store, includeOrders);
	}

	/** I-09. */
	public String dnsSetup(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.MANAGER).store();
		return ExportTexts.dnsSetup(store);
	}

	/** I-06. */
	public ExportStarted start(String storeId, String userId, ExportRequest request, String ip, String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.MANAGER).store();
		if (StoreDocument.PROVISIONING.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"The store is still being provisioned, export it once it is live");
		}
		ExportRequest r = request == null ? new ExportRequest() : request;
		boolean includeAdmin = r.getIncludeAdmin() == null || r.getIncludeAdmin();
		boolean includeCredentials = Boolean.TRUE.equals(r.getIncludeCredentials());
		boolean includeOrders = Boolean.TRUE.equals(r.getIncludeOrders());
		ExportDocument export = exports.save(ExportDocument.builder().storeId(storeId).state(ExportDocument.QUEUED)
				.includeAdmin(includeAdmin).includeCredentials(includeCredentials).includeOrders(includeOrders)
				.createdBy(userId).build());
		JobDocument job = jobs.create(storeId, JobDocument.EXPORT, userId,
				List.of(new StepDef("config", "Sanitising your store configuration"),
						new StepDef("files", "Collecting the site files"),
						new StepDef("zip", "Building the ZIP archive")),
				Map.of("exportId", export.getId()));
		export.setJobId(job.getId());
		exports.save(export);
		audit.logStore(userId, storeId, export.getId(), AuditAction.EXPORT_CREATED, ip, userAgent);
		dispatcher.submit(job.getId());
		return new ExportStarted(export.getId(), job.getId());
	}

	/** I-07. */
	public ExportView status(String storeId, String exportId, String userId) {
		access.require(storeId, userId, StoreRole.MANAGER);
		ExportDocument export = find(storeId, exportId);
		return view(export);
	}

	ExportView view(ExportDocument export) {
		boolean expired = export.getExpiresAt() != null && export.getExpiresAt().isBefore(Instant.now());
		String state = expired ? "expired" : export.getState();
		boolean ready = ExportDocument.DONE.equals(export.getState()) && !expired;
		String url = ready ? "/api/v1/stores/" + export.getStoreId() + "/export/" + export.getId()
				+ "/download?token=" + URLEncoder.encode(token(export), StandardCharsets.UTF_8) : null;
		return new ExportView(export.getId(), export.getJobId(), state, export.getBytes(), export.getFiles(),
				export.isStandalone(), export.getFileName(), url, export.getExpiresAt(), export.getError());
	}

	/** {@code exportId|storeId|expiresAtEpochSeconds}, HMAC signed. The link dies with the export. */
	private String token(ExportDocument export) {
		return secrets.sign(TOKEN_LABEL, export.getId() + "|" + export.getStoreId() + "|"
				+ export.getExpiresAt().getEpochSecond());
	}

	public record Download(byte[] bytes, String fileName) {
	}

	/** I-08: needs the member's bearer token and a valid, unexpired signed token. */
	public Download download(String storeId, String exportId, String userId, String token) {
		access.require(storeId, userId, StoreRole.MANAGER);
		ExportDocument export = find(storeId, exportId);
		String payload = secrets.verify(TOKEN_LABEL, token);
		String[] parts = payload == null ? new String[0] : payload.split("\\|");
		if (parts.length != 3 || !parts[0].equals(exportId) || !parts[1].equals(storeId)) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "The download link is not valid");
		}
		long expires;
		try {
			expires = Long.parseLong(parts[2]);
		} catch (NumberFormatException ex) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "The download link is not valid");
		}
		if (expires < Instant.now().getEpochSecond() || export.getExpiresAt() == null
				|| export.getExpiresAt().isBefore(Instant.now())) {
			throw new ApiException(HttpStatus.GONE, ErrorCode.GONE,
					"The download link has expired, build the export again");
		}
		if (!ExportDocument.DONE.equals(export.getState())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "The export is not ready");
		}
		byte[] bytes = storage.get(export.getStorageKey()).orElseThrow(() -> new ApiException(HttpStatus.GONE,
				ErrorCode.GONE, "The export file is gone, build it again"));
		return new Download(bytes, export.getFileName());
	}

	ExportDocument find(String storeId, String exportId) {
		return exports.findByIdAndStoreId(exportId, storeId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
				ErrorCode.NOT_FOUND, "Export not found"));
	}

	long ttlSeconds() {
		return props.getExportTtlSeconds();
	}

	/** Removes expired archives from disk and from Mongo. */
	@Scheduled(fixedDelayString = "${export.cleanup-ms:300000}", initialDelayString = "${export.cleanup-ms:300000}")
	void cleanup() {
		try {
			for (ExportDocument export : exports.findByExpiresAtBefore(Instant.now())) {
				if (export.getStorageKey() != null) {
					storage.deletePrefix(export.getStorageKey());
				}
				exports.delete(export);
			}
		} catch (RuntimeException ex) {
			log.warn("Export cleanup failed: {}", ex.getMessage());
		}
	}
}
