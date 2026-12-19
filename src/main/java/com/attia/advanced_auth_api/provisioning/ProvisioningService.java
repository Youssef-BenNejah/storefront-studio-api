package com.attia.advanced_auth_api.provisioning;

import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.Blueprint;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.ErrorView;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.JobView;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.LogLine;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.ProvisioningView;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.SectionView;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.StepView;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDesignRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreUpdater;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** G-01 … G-07: starts, reports, streams, skips, retries and cancels the provisioning job of a store. */
@Service
public class ProvisioningService {
	private static final int LOG_TAIL = 40;

	private final JobService jobs;
	private final JobDispatcher dispatcher;
	private final JobEvents events;
	private final JobEventRepository eventRepository;
	private final StoreAccessService access;
	private final StoreUpdater updater;
	private final StoreDesignRepository designs;
	private final AuditService audit;
	private final AppProperties app;
	private final MongoTemplate mongo;
	private final ObjectMapper mapper;

	public ProvisioningService(JobService jobs, JobDispatcher dispatcher, JobEvents events,
			JobEventRepository eventRepository, StoreAccessService access,
			StoreUpdater updater, StoreDesignRepository designs, AuditService audit, AppProperties app,
			MongoTemplate mongo, ObjectMapper mapper) {
		this.jobs = jobs;
		this.dispatcher = dispatcher;
		this.events = events;
		this.eventRepository = eventRepository;
		this.access = access;
		this.updater = updater;
		this.designs = designs;
		this.audit = audit;
		this.app = app;
		this.mongo = mongo;
		this.mapper = mapper;
	}

	// ------------------------------------------------------------------ F-01 hook

	/**
	 * Creates the provisioning job of a new store and starts it. In {@code instant} mode (demo features only) the
	 * whole job runs inside this call and leaves DNS and SSL pending, which is the pre-phase-5 behaviour that the
	 * earlier phases' tests and the demo seed rely on.
	 */
	public JobDocument start(StoreDocument store, String userId, Map<String, Object> options, boolean instant,
			String ip, String userAgent) {
		long products = mongo.count(Query.query(Criteria.where("storeId").is(store.getId()).and("deletedAt").is(null)),
				ProductDocument.class);
		long categories = mongo.count(Query.query(Criteria.where("storeId").is(store.getId())),
				CategoryDocument.class);
		Map<String, Object> all = new java.util.LinkedHashMap<>(options);
		all.put("instant", instant);
		all.put("simulateDnsDelay", false);
		all.put("skipWait", false);
		JobDocument job = jobs.create(store.getId(), JobDocument.PROVISIONING, userId,
				ProvisioningSteps.definitions(store, products, categories), all);
		updater.apply(store.getId(), new Update().set("provisioning.jobId", job.getId()));
		store.setProvisioning(new StoreDocument.Provisioning(job.getId(), null));
		audit.logStore(userId, store.getId(), job.getId(), AuditAction.PROVISIONING_STARTED, ip, userAgent);
		if (instant) {
			dispatcher.runNow(job.getId());
		} else {
			dispatcher.submit(job.getId());
		}
		return job;
	}

	// ------------------------------------------------------------------ G-01

	public ProvisioningView view(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		return toView(store, currentJob(store));
	}

	private JobDocument currentJob(StoreDocument store) {
		String jobId = store.getProvisioning() == null ? null : store.getProvisioning().getJobId();
		if (jobId == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
					"This store was created before provisioning jobs existed");
		}
		return jobs.get(jobId);
	}

	private ProvisioningView toView(StoreDocument store, JobDocument job) {
		List<LogLine> tail = new ArrayList<>();
		for (JobEventDocument event : eventRepository.findByJobIdAndNameOrderBySeqDesc(job.getId(), "log",
				PageRequest.of(0, LOG_TAIL))) {
			try {
				JsonNode node = mapper.readTree(event.getData());
				tail.add(new LogLine(node.path("line").asText(), node.path("level").asText("info"), event.getAt()));
			} catch (java.io.IOException ex) {
				// a malformed line is skipped
			}
		}
		Collections.reverse(tail);
		return new ProvisioningView(job.getId(), job.getState(), steps(job), tail, blueprint(store),
				job.isDelayNotice(), error(job), job.flag("simulateDnsDelay"));
	}

	static List<StepView> steps(JobDocument job) {
		return job.getSteps().stream().map(s -> new StepView(s.getId(), s.getLabel(), s.getState(), s.getDetail()))
				.toList();
	}

	static ErrorView error(JobDocument job) {
		return job.getError() == null ? null : new ErrorView(job.getError().getStepId(), job.getError().getCode(),
				job.getError().getMessage());
	}

	private Blueprint blueprint(StoreDocument store) {
		DesignConfig design = store.getPublishedDesignVersion() == null ? null
				: designs.findByStoreIdAndVersion(store.getId(), store.getPublishedDesignVersion())
						.map(StoreDesignDocument::getConfig).orElse(null);
		List<String> pages = new ArrayList<>(List.of("Home", "Collection", "Product", "Cart", "Checkout"));
		if (store.getSettings() != null) {
			pages.addAll(store.getSettings().getPages());
		}
		List<SectionView> sections = design == null ? List.of() : design.getSections().stream()
				.map(s -> new SectionView(s.getId(), s.isEnabled(), s.getVariant())).toList();
		List<String> swatches = design == null ? List.of() : List.of(design.getPalette().getPrimary(),
				design.getPalette().getSecondary(), design.getPalette().getAccent(),
				design.getPalette().getBackground(), design.getPalette().getSurface());
		long products = mongo.count(Query.query(Criteria.where("storeId").is(store.getId()).and("deletedAt").is(null)),
				ProductDocument.class);
		return new Blueprint(pages, sections, (int) products, swatches);
	}

	// ------------------------------------------------------------------ G-02

	public SseEmitter stream(String storeId, String userId, long lastEventId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		JobDocument job = currentJob(store);
		return events.subscribe(job.getId(), lastEventId, job.isTerminal());
	}

	// ------------------------------------------------------------------ G-03 / G-07

	public ProvisioningView skipWait(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		requireDemo();
		JobDocument job = currentJob(store);
		if (job.isTerminal()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"The provisioning job is already " + job.getState());
		}
		jobs.setOption(job.getId(), "skipWait", true);
		return toView(store, jobs.get(job.getId()));
	}

	public ProvisioningView options(String storeId, String userId, Boolean simulateDnsDelay) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		requireDemo();
		JobDocument job = currentJob(store);
		if (job.isTerminal() || simulateDnsDelay == null) {
			throw new ApiException(job.isTerminal() ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_ENTITY,
					job.isTerminal() ? ErrorCode.INVALID_TRANSITION : ErrorCode.VALIDATION_FAILED,
					job.isTerminal() ? "The provisioning job is already " + job.getState()
							: "simulateDnsDelay is required");
		}
		jobs.setOption(job.getId(), "simulateDnsDelay", simulateDnsDelay);
		return toView(store, jobs.get(job.getId()));
	}

	private void requireDemo() {
		if (!app.isDemoFeatures()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.DEMO_ONLY,
					"This option is only available in demo mode");
		}
	}

	// ------------------------------------------------------------------ G-04 / G-05

	public ProvisioningView retry(String storeId, String userId, String ip, String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		JobDocument job = currentJob(store);
		JobDocument requeued = jobs.requeue(job.getId()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
				ErrorCode.INVALID_TRANSITION, "Only a failed or cancelled job can be retried (it is "
						+ job.getState() + ")"));
		audit.logStore(userId, storeId, job.getId(), AuditAction.PROVISIONING_RETRIED, ip, userAgent);
		dispatcher.submit(requeued.getId());
		return toView(store, requeued);
	}

	public ProvisioningView cancel(String storeId, String userId, String ip, String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		JobDocument job = currentJob(store);
		if (!jobs.cancel(job.getId())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"Only a queued, running or waiting job can be cancelled (it is " + job.getState() + ")");
		}
		events.emit(job.getId(), "error", Map.of("stepId", "", "code", "CANCELLED", "message",
				"Provisioning was cancelled"));
		audit.logStore(userId, storeId, job.getId(), AuditAction.PROVISIONING_CANCELLED, ip, userAgent);
		return toView(store, jobs.get(job.getId()));
	}

	// ------------------------------------------------------------------ G-06

	public JobView job(String jobId, String userId) {
		JobDocument job = jobs.find(jobId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
				ErrorCode.NOT_FOUND, "Job not found"));
		StoreRole minimum = JobDocument.PROVISIONING.equals(job.getType()) ? StoreRole.OWNER : StoreRole.MANAGER;
		access.require(job.getStoreId(), userId, minimum);
		return new JobView(job.getId(), job.getType(), job.getState(), steps(job), job.getResult(), error(job),
				job.getCreatedAt(), job.getFinishedAt());
	}
}
