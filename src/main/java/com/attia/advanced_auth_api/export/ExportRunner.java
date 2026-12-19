package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.media.MediaStorage;
import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobRunner;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.provisioning.ProvisioningProperties;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/** I-06 worker: assembles the ZIP (standalone build + sanitised config + hosting files + docs). */
@Component
public class ExportRunner implements JobRunner {
	private static final Logger log = LoggerFactory.getLogger(ExportRunner.class);

	private final JobService jobs;
	private final ExportRepository exports;
	private final StoreRepository stores;
	private final ExportConfigBuilder configBuilder;
	private final StandaloneBundle bundle;
	private final MediaStorage storage;
	private final MongoTemplate mongo;
	private final ObjectMapper mapper;
	private final ProvisioningProperties props;

	public ExportRunner(JobService jobs, ExportRepository exports, StoreRepository stores,
			ExportConfigBuilder configBuilder, StandaloneBundle bundle, MediaStorage storage, MongoTemplate mongo,
			ObjectMapper mapper, ProvisioningProperties props) {
		this.jobs = jobs;
		this.exports = exports;
		this.stores = stores;
		this.configBuilder = configBuilder;
		this.bundle = bundle;
		this.storage = storage;
		this.mongo = mongo;
		this.mapper = mapper;
		this.props = props;
	}

	@Override
	public String type() {
		return JobDocument.EXPORT;
	}

	@Override
	public void run(JobDocument job) {
		String exportId = String.valueOf(job.getOptions().get("exportId"));
		ExportDocument export = exports.findById(exportId).orElse(null);
		StoreDocument store = stores.findById(job.getStoreId()).orElse(null);
		if (export == null || store == null) {
			jobs.fail(job.getId(), 0, "config", "NOT_FOUND", "The store or the export no longer exists");
			return;
		}
		try {
			export.setState(ExportDocument.RUNNING);
			exports.save(export);
			Map<String, byte[]> files = new LinkedHashMap<>();

			jobs.stepState(job.getId(), 0, JobDocument.STEP_RUNNING, null);
			byte[] config = mapper.writerWithDefaultPrettyPrinter()
					.writeValueAsBytes(configBuilder.build(store, export.isIncludeOrders()));
			jobs.stepState(job.getId(), 0, JobDocument.STEP_DONE, null);

			jobs.stepState(job.getId(), 1, JobDocument.STEP_RUNNING, null);
			Map<String, byte[]> site = bundle.files(export.isIncludeAdmin());
			boolean standalone = site.containsKey("index.html");
			files.putAll(site);
			String domain = store.getDomain().getName();
			files.put("store.config.json", config);
			files.put("CNAME", text(domain + "\n"));
			files.put("_redirects", text(ExportTexts.redirects(domain)));
			files.put("vercel.json", text(ExportTexts.vercel(domain)));
			files.put("robots.txt", text(ExportTexts.robots(domain)));
			List<ProductDocument> products = mongo.find(Query.query(Criteria.where("storeId").is(store.getId())
					.and("deletedAt").is(null)), ProductDocument.class);
			files.put("sitemap.xml", text(ExportTexts.sitemap(domain, products)));
			files.put("DNS-SETUP.md", text(ExportTexts.dnsSetup(store)));
			files.put("README.md", text(ExportTexts.readme(store, standalone)));
			if (export.isIncludeCredentials()) {
				String email = store.getCredentials() != null && store.getCredentials().getEmail() != null
						? store.getCredentials().getEmail() : store.getIdentity().getEmail();
				files.put("ADMIN-CREDENTIALS.txt", text(ExportTexts.credentials(store, email)));
			}
			jobs.stepState(job.getId(), 1, JobDocument.STEP_DONE, files.size() + " files");

			jobs.stepState(job.getId(), 2, JobDocument.STEP_RUNNING, null);
			byte[] zip = zip(files);
			String key = "exports/" + store.getId() + "/" + export.getId() + ".zip";
			storage.put(key, zip);
			Instant expires = Instant.now().plusSeconds(props.getExportTtlSeconds());
			export.setStorageKey(key);
			export.setBytes(zip.length);
			export.setFiles(new ArrayList<>(files.keySet()));
			export.setStandalone(standalone);
			export.setFileName(domain.replaceAll("[^a-zA-Z0-9.-]", "-") + "-site.zip");
			export.setExpiresAt(expires);
			export.setState(ExportDocument.DONE);
			exports.save(export);
			jobs.stepState(job.getId(), 2, JobDocument.STEP_DONE, zip.length + " bytes");
			jobs.finish(job.getId(), Map.of("exportId", export.getId(), "bytes", zip.length, "files",
					files.size()));
		} catch (IOException | RuntimeException ex) {
			log.warn("Export {} failed", exportId, ex);
			export.setState(ExportDocument.FAILED);
			export.setError(ex.getMessage());
			exports.save(export);
			jobs.fail(job.getId(), 2, "zip", "EXPORT_FAILED", "The archive could not be built");
		}
	}

	private static byte[] text(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	private static byte[] zip(Map<String, byte[]> files) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(out)) {
			zip.setLevel(Deflater.DEFAULT_COMPRESSION);
			for (Map.Entry<String, byte[]> file : files.entrySet()) {
				ZipEntry entry = new ZipEntry(file.getKey());
				entry.setTime(0L);
				zip.putNextEntry(entry);
				zip.write(file.getValue());
				zip.closeEntry();
			}
		}
		return out.toByteArray();
	}
}
