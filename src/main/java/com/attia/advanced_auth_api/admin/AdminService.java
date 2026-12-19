package com.attia.advanced_auth_api.admin;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.provisioning.JobDispatcher;
import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.reference.ReferenceOverrides;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.PasswordService;
import com.attia.advanced_auth_api.service.SessionService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreUpdater;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.bson.Document;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Super-admin operations V-01 … V-12. Every mutation also writes a semantic audit entry (actorType "admin"). */
@Service
public class AdminService {
	public static final Duration IMPERSONATION_TTL = Duration.ofMinutes(15);
	public static final String DEMO_MODE = "DEMO_MODE";

	private final MongoTemplate mongo;
	private final UserRepository users;
	private final PasswordService passwords;
	private final SessionService sessions;
	private final StoreUpdater storeUpdater;
	private final JobService jobs;
	private final JobDispatcher dispatcher;
	private final JwtTokenProvider jwt;
	private final AuditService audit;
	private final ReferenceOverrides overrides;
	private final AppProperties props;
	private final com.attia.advanced_auth_api.webhook.WebhookService webhooks;

	public AdminService(MongoTemplate mongo, UserRepository users, PasswordService passwords,
			SessionService sessions, StoreUpdater storeUpdater, JobService jobs, JobDispatcher dispatcher,
			JwtTokenProvider jwt, AuditService audit, ReferenceOverrides overrides, AppProperties props,
			com.attia.advanced_auth_api.webhook.WebhookService webhooks) {
		this.webhooks = webhooks;
		this.mongo = mongo;
		this.users = users;
		this.passwords = passwords;
		this.sessions = sessions;
		this.storeUpdater = storeUpdater;
		this.jobs = jobs;
		this.dispatcher = dispatcher;
		this.jwt = jwt;
		this.audit = audit;
		this.overrides = overrides;
		this.props = props;
	}

	// ------------------------------------------------------------------ V-01 / V-02 users

	public record UserRow(String id, String email, String fullName, Role role, boolean enabled, boolean locked,
			boolean emailVerified, boolean twoFactorEnabled, Instant createdAt, long storeCount) {
	}

	public record UserPatch(Boolean enabled, Boolean locked, Role role, Boolean forcePasswordReset) {
	}

	public PageResponse<UserRow> users(String q, Role role, Boolean enabled, PageRequestParams paging) {
		Criteria c = new Criteria();
		List<Criteria> all = new ArrayList<>();
		if (q != null && !q.isBlank()) {
			Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("email").regex(p), Criteria.where("fullName")
					.regex(p)));
		}
		if (role != null) {
			all.add(Criteria.where("role").is(role.name()));
		}
		if (enabled != null) {
			all.add(Criteria.where("enabled").is(enabled));
		}
		if (!all.isEmpty()) {
			c = new Criteria().andOperator(all.toArray(new Criteria[0]));
		}
		Pageable pageable = paging.toPageable(java.util.Set.of("createdAt", "email", "fullName"));
		if (pageable.getSort().isUnsorted()) {
			pageable = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable
					.getPageSize(), org.springframework.data.domain.Sort.by("createdAt").descending());
		}
		Page<UserDocument> page = page(Query.query(c), pageable, UserDocument.class);
		return PageResponse.of(page, this::row);
	}

	private UserRow row(UserDocument u) {
		long stores = mongo.count(Query.query(Criteria.where("userId").is(u.getId())), "store_members");
		return new UserRow(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isEnabled(), u.isLocked(),
				u.isEmailVerified(), u.isTwoFactorEnabled(), u.getCreatedAt(), stores);
	}

	public Map<String, Object> user(String id) {
		UserDocument u = find(id);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("user", row(u));
		out.put("failedAttempts", u.getFailedAttempts());
		out.put("lockExpiresAt", u.getLockExpiresAt());
		out.put("memberships", mongo.find(Query.query(Criteria.where("userId").is(id)), Document.class,
				"store_members").stream().map(m -> Map.of("storeId", String.valueOf(m.get("storeId")), "role",
						String.valueOf(m.get("role")))).toList());
		out.put("recentAudit", mongo.find(Query.query(Criteria.where("userId").is(id)).with(
				org.springframework.data.domain.Sort.by("createdAt").descending()).limit(20),
				AuditLogDocument.class).stream().map(this::auditRow).toList());
		return out;
	}

	public UserRow patchUser(String adminId, String id, UserPatch patch, String ip, String ua) {
		UserDocument u = find(id);
		Map<String, Object> changes = new LinkedHashMap<>();
		boolean self = id.equals(adminId);
		if (patch.enabled() != null && patch.enabled() != u.isEnabled()) {
			if (self && !patch.enabled()) {
				throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "You cannot disable yourself");
			}
			u.setEnabled(patch.enabled());
			changes.put("enabled", patch.enabled());
			if (!patch.enabled()) {
				sessions.revokeAllOf(id);
			}
		}
		if (patch.locked() != null && patch.locked() != u.isLocked()) {
			u.setLocked(patch.locked());
			if (!patch.locked()) {
				u.setFailedAttempts(0);
				u.setLockExpiresAt(null);
			}
			changes.put("locked", patch.locked());
		}
		if (patch.role() != null && patch.role() != u.getRole()) {
			if (self) {
				throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "You cannot change your own role");
			}
			u.setRole(patch.role());
			changes.put("role", patch.role().name());
			sessions.revokeAllOf(id);
		}
		if (!changes.isEmpty()) {
			users.save(u);
		}
		if (Boolean.TRUE.equals(patch.forcePasswordReset())) {
			sessions.revokeAllOf(id);
			passwords.forgotPassword(u.getEmail(), ip, ua);
			changes.put("forcePasswordReset", true);
		}
		if (!changes.isEmpty()) {
			audit.logEvent("admin", adminId, null, AuditAction.ADMIN_USER_UPDATED, "user", id, changes, ip, ua);
		}
		return row(u);
	}

	private UserDocument find(String id) {
		return users.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
				"User not found"));
	}

	// ------------------------------------------------------------------ V-03 / V-04 stores

	public record StoreRow(String id, String name, String slug, String status, String ownerId, String ownerEmail,
			String domain, String dnsStatus, String sslStatus, double revenue, long orders, String health,
			Instant createdAt, Instant suspendedAt) {
	}

	public PageResponse<StoreRow> stores(String q, String status, PageRequestParams paging) {
		List<Criteria> all = new ArrayList<>();
		if (q != null && !q.isBlank()) {
			Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("identity.name").regex(p), Criteria.where("slug")
					.regex(p), Criteria.where("domainKey").regex(p)));
		}
		if (status != null && !status.isBlank()) {
			all.add(Criteria.where("status").is(status));
		}
		Criteria c = all.isEmpty() ? new Criteria() : new Criteria().andOperator(all.toArray(new Criteria[0]));
		Pageable pageable = paging.toPageable(java.util.Set.of("createdAt", "slug", "status"));
		if (pageable.getSort().isUnsorted()) {
			pageable = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable
					.getPageSize(), org.springframework.data.domain.Sort.by("createdAt").descending());
		}
		return PageResponse.of(page(Query.query(c), pageable, StoreDocument.class), this::storeRow);
	}

	private StoreRow storeRow(StoreDocument s) {
		UserDocument owner = s.getOwnerId() == null ? null : users.findById(s.getOwnerId()).orElse(null);
		double revenue = 0;
		long orders = 0;
		for (Document row : mongo.getCollection("orders").aggregate(List.of(
				new Document("$match", new Document("storeId", s.getId()).append("status", new Document("$ne",
						"cancelled"))), new Document("$group", new Document("_id", null).append("revenue",
								new Document("$sum", "$total")).append("n", new Document("$sum", 1)))))) {
			revenue = ((Number) row.get("revenue")).doubleValue();
			orders = ((Number) row.get("n")).longValue();
		}
		JobDocument failed = mongo.findOne(Query.query(Criteria.where("storeId").is(s.getId()).and("state")
				.is(JobDocument.FAILED)), JobDocument.class);
		String health = StoreDocument.SUSPENDED.equals(s.getStatus()) ? "suspended" : failed != null ? "attention"
				: "ok";
		StoreDocument.Domain d = s.getDomain();
		return new StoreRow(s.getId(), s.getIdentity() == null ? null : s.getIdentity().getName(), s.getSlug(),
				s.getStatus(), s.getOwnerId(), owner == null ? null : owner.getEmail(), d == null ? null : d
						.getName(), d == null ? null : d.getDnsStatus(), d == null ? null : d.getSslStatus(),
				Math.round(revenue * 100) / 100.0, orders, health, s.getCreatedAt(), s.getSuspendedAt());
	}

	public Map<String, Object> store(String id) {
		StoreDocument s = findStore(id);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("store", storeRow(s));
		out.put("jobs", mongo.find(Query.query(Criteria.where("storeId").is(id)).with(
				org.springframework.data.domain.Sort.by("createdAt").descending()).limit(20), JobDocument.class)
				.stream().map(this::jobRow).toList());
		out.put("members", mongo.find(Query.query(Criteria.where("storeId").is(id)), Document.class,
				"store_members").stream().map(m -> Map.of("userId", String.valueOf(m.get("userId")), "role",
						String.valueOf(m.get("role")))).toList());
		out.put("recentErrors", mongo.find(Query.query(Criteria.where("storeId").is(id).and("state").is(
				JobDocument.FAILED)).limit(10), JobDocument.class).stream().map(this::jobRow).toList());
		out.put("suspendReason", s.getSuspendReason());
		return out;
	}

	private StoreDocument findStore(String id) {
		StoreDocument s = mongo.findById(id, StoreDocument.class);
		if (s == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Store not found");
		}
		return s;
	}

	// ------------------------------------------------------------------ V-05 / V-06

	public StoreRow suspend(String adminId, String id, String reason, String ip, String ua) {
		StoreDocument s = findStore(id);
		if (!StoreDocument.LIVE.equals(s.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"Only a live store can be suspended (it is " + s.getStatus() + ")");
		}
		storeUpdater.apply(id, new Update().set("status", StoreDocument.SUSPENDED).set("suspendedAt", Instant.now())
				.set("suspendReason", reason));
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("reason", reason);
		audit.logEvent("admin", adminId, id, AuditAction.ADMIN_STORE_SUSPENDED, "store", id, meta, ip, ua);
		webhooks.emit(id, "store.suspended", new LinkedHashMap<>(Map.of("storeId", id)));
		return storeRow(findStore(id));
	}

	public StoreRow unsuspend(String adminId, String id, String ip, String ua) {
		StoreDocument s = findStore(id);
		if (!StoreDocument.SUSPENDED.equals(s.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "The store is not suspended");
		}
		storeUpdater.apply(id, new Update().set("status", StoreDocument.LIVE).unset("suspendedAt")
				.unset("suspendReason"));
		audit.logEvent("admin", adminId, id, AuditAction.ADMIN_STORE_UNSUSPENDED, "store", id, null, ip, ua);
		return storeRow(findStore(id));
	}

	/** V-06: a 15 minute platform token of the store's owner, usable on that store only. Audited before it exists. */
	public Map<String, Object> impersonate(String adminId, String storeId, String ip, String ua) {
		StoreDocument s = findStore(storeId);
		UserDocument owner = find(s.getOwnerId());
		Instant expires = Instant.now().plus(IMPERSONATION_TTL);
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("ownerId", owner.getId());
		meta.put("expiresAt", expires.toString());
		audit.recordNow("admin", adminId, storeId, AuditAction.ADMIN_IMPERSONATION_STARTED, "store", storeId, meta,
				ip, ua);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("accessToken", jwt.generateImpersonationToken(owner, adminId, storeId, IMPERSONATION_TTL));
		out.put("expiresAt", expires);
		out.put("storeId", storeId);
		out.put("ownerId", owner.getId());
		out.put("impersonating", true);
		return out;
	}

	// ------------------------------------------------------------------ V-07 metrics

	public Map<String, Object> metrics() {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("users", mongo.count(new Query(), UserDocument.class));
		Map<String, Long> byStatus = new LinkedHashMap<>();
		for (Document row : mongo.getCollection("stores").aggregate(List.of(new Document("$group",
				new Document("_id", "$status").append("n", new Document("$sum", 1)))))) {
			byStatus.put(String.valueOf(row.get("_id")), ((Number) row.get("n")).longValue());
		}
		out.put("storesByStatus", byStatus);
		out.put("stores", byStatus.values().stream().mapToLong(Long::longValue).sum());
		double gmv = 0;
		long orders = 0;
		for (Document row : mongo.getCollection("orders").aggregate(List.of(
				new Document("$match", new Document("status", new Document("$ne", "cancelled"))),
				new Document("$group", new Document("_id", null).append("gmv", new Document("$sum", "$total"))
						.append("n", new Document("$sum", 1)))))) {
			gmv = ((Number) row.get("gmv")).doubleValue();
			orders = ((Number) row.get("n")).longValue();
		}
		out.put("gmv", Math.round(gmv * 100) / 100.0);
		out.put("orders", orders);

		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		Date since = Date.from(today.minusDays(29).atStartOfDay().toInstant(ZoneOffset.UTC));
		Map<String, Long> signups = new LinkedHashMap<>();
		for (int i = 29; i >= 0; i--) {
			signups.put(today.minusDays(i).toString(), 0L);
		}
		for (Document row : mongo.getCollection("users").aggregate(List.of(
				new Document("$match", new Document("createdAt", new Document("$gte", since))),
				new Document("$group", new Document("_id", new Document("$dateToString", new Document("format",
						"%Y-%m-%d").append("date", "$createdAt"))).append("n", new Document("$sum", 1)))))) {
			signups.computeIfPresent((String) row.get("_id"), (k, v) -> ((Number) row.get("n")).longValue());
		}
		out.put("signupsPerDay", signups.entrySet().stream().map(e -> Map.of("date", e.getKey(), "count",
				e.getValue())).toList());

		long done = mongo.count(Query.query(Criteria.where("type").is(JobDocument.PROVISIONING).and("state")
				.is(JobDocument.DONE)), JobDocument.class);
		long failed = mongo.count(Query.query(Criteria.where("type").is(JobDocument.PROVISIONING).and("state")
				.is(JobDocument.FAILED)), JobDocument.class);
		double totalMillis = 0;
		long timed = 0;
		for (JobDocument j : mongo.find(Query.query(Criteria.where("type").is(JobDocument.PROVISIONING).and(
				"state").is(JobDocument.DONE).and("finishedAt").ne(null)).limit(500), JobDocument.class)) {
			if (j.getCreatedAt() != null && j.getFinishedAt() != null) {
				totalMillis += Duration.between(j.getCreatedAt(), j.getFinishedAt()).toMillis();
				timed++;
			}
		}
		Map<String, Object> provisioning = new LinkedHashMap<>();
		provisioning.put("done", done);
		provisioning.put("failed", failed);
		provisioning.put("successRate", done + failed == 0 ? null : Math.round(done * 1000.0 / (done + failed))
				/ 10.0);
		provisioning.put("averageSeconds", timed == 0 ? null : Math.round(totalMillis / timed / 100.0) / 10.0);
		out.put("provisioning", provisioning);
		return out;
	}

	// ------------------------------------------------------------------ V-08 jobs

	public Map<String, Object> jobRow(JobDocument j) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", j.getId());
		m.put("storeId", j.getStoreId());
		m.put("type", j.getType());
		m.put("state", j.getState());
		m.put("attempts", j.getAttempts());
		m.put("error", j.getError());
		m.put("createdAt", j.getCreatedAt());
		m.put("finishedAt", j.getFinishedAt());
		return m;
	}

	public PageResponse<Map<String, Object>> jobs(String state, String type, PageRequestParams paging) {
		List<Criteria> all = new ArrayList<>();
		if (state != null && !state.isBlank()) {
			all.add(Criteria.where("state").is(state));
		}
		if (type != null && !type.isBlank()) {
			all.add(Criteria.where("type").is(type));
		}
		Criteria c = all.isEmpty() ? new Criteria() : new Criteria().andOperator(all.toArray(new Criteria[0]));
		Pageable pageable = org.springframework.data.domain.PageRequest.of(Math.max(paging.getPage(), 1) - 1,
				Math.min(Math.max(paging.getPageSize(), 1), 100), org.springframework.data.domain.Sort.by(
						"createdAt").descending());
		return PageResponse.of(page(Query.query(c), pageable, JobDocument.class), this::jobRow);
	}

	public Map<String, Object> retryJob(String adminId, String jobId, String ip, String ua) {
		JobDocument job = jobs.find(jobId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
				ErrorCode.NOT_FOUND, "Job not found"));
		JobDocument requeued = jobs.requeue(job.getId()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
				ErrorCode.INVALID_TRANSITION, "Only a failed or cancelled job can be retried (it is "
						+ job.getState() + ")"));
		audit.logEvent("admin", adminId, job.getStoreId(), AuditAction.ADMIN_JOB_RETRIED, "job", jobId, null, ip, ua);
		dispatcher.submit(requeued.getId());
		return jobRow(requeued);
	}

	// ------------------------------------------------------------------ V-09 audit

	public Map<String, Object> auditRow(AuditLogDocument a) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", a.getId());
		m.put("at", a.getCreatedAt());
		m.put("actorType", a.getActorType() == null ? "user" : a.getActorType());
		m.put("actorId", a.getUserId());
		m.put("storeId", a.getStoreId());
		m.put("action", a.getAction() == null ? null : a.getAction().name());
		m.put("targetType", a.getTargetType());
		m.put("targetId", a.getTargetId());
		m.put("meta", a.getMeta());
		m.put("ip", a.getIpAddress());
		return m;
	}

	public PageResponse<Map<String, Object>> audit(String actor, String action, String storeId, Instant from,
			Instant to, PageRequestParams paging) {
		List<Criteria> all = new ArrayList<>();
		if (actor != null && !actor.isBlank()) {
			all.add(Criteria.where("userId").is(actor));
		}
		if (action != null && !action.isBlank()) {
			try {
				all.add(Criteria.where("action").is(AuditAction.valueOf(action.toUpperCase())));
			} catch (IllegalArgumentException ex) {
				throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Unknown action: " + action);
			}
		}
		if (storeId != null && !storeId.isBlank()) {
			all.add(Criteria.where("storeId").is(storeId));
		}
		if (from != null) {
			all.add(Criteria.where("createdAt").gte(from));
		}
		if (to != null) {
			all.add(Criteria.where("createdAt").lt(to));
		}
		Criteria c = all.isEmpty() ? new Criteria() : new Criteria().andOperator(all.toArray(new Criteria[0]));
		Pageable pageable = org.springframework.data.domain.PageRequest.of(Math.max(paging.getPage(), 1) - 1,
				Math.min(Math.max(paging.getPageSize(), 1), 100), org.springframework.data.domain.Sort.by(
						"createdAt").descending());
		return PageResponse.of(page(Query.query(c), pageable, AuditLogDocument.class), this::auditRow);
	}

	// ------------------------------------------------------------------ V-10 reference overrides

	public List<ReferenceOverrideDocument> overrides() {
		return mongo.findAll(ReferenceOverrideDocument.class);
	}

	public ReferenceOverrideDocument setOverride(String adminId, String list, String itemId, Map<String, Object> value,
			boolean removed, String ip, String ua) {
		overrides.requireList(list);
		if (!removed && (value == null || value.isEmpty())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "value is required");
		}
		Map<String, Object> clean = removed ? null : new LinkedHashMap<>(value);
		if (clean != null) {
			clean.put("id", itemId);
		}
		ReferenceOverrideDocument doc = overrides.save(list, itemId, clean, removed, adminId);
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("list", list);
		meta.put("removed", removed);
		audit.logEvent("admin", adminId, null, AuditAction.ADMIN_REFERENCE_CHANGED, "reference", list + "/" + itemId,
				meta, ip, ua);
		return doc;
	}

	public void clearOverride(String adminId, String list, String itemId, String ip, String ua) {
		overrides.requireList(list);
		overrides.delete(list, itemId);
		audit.logEvent("admin", adminId, null, AuditAction.ADMIN_REFERENCE_CHANGED, "reference", list + "/" + itemId,
				Map.of("list", list, "cleared", true), ip, ua);
	}

	// ------------------------------------------------------------------ V-11 domains

	public PageResponse<Map<String, Object>> domains(String q, PageRequestParams paging) {
		List<Criteria> all = new ArrayList<>();
		all.add(Criteria.where("domain.name").ne(null));
		if (q != null && !q.isBlank()) {
			all.add(Criteria.where("domain.name").regex(Pattern.compile(Pattern.quote(q.trim()),
					Pattern.CASE_INSENSITIVE)));
		}
		Pageable pageable = org.springframework.data.domain.PageRequest.of(Math.max(paging.getPage(), 1) - 1,
				Math.min(Math.max(paging.getPageSize(), 1), 100), org.springframework.data.domain.Sort.by(
						"domain.name"));
		return PageResponse.of(page(Query.query(new Criteria().andOperator(all.toArray(new Criteria[0]))),
				pageable, StoreDocument.class), s -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("storeId", s.getId());
					m.put("domain", s.getDomain().getName());
					m.put("mode", s.getDomain().getMode());
					m.put("registrar", s.getDomain().getRegistrar());
					m.put("dnsStatus", s.getDomain().getDnsStatus());
					m.put("sslStatus", s.getDomain().getSslStatus());
					m.put("verifiedAt", s.getDomain().getVerifiedAt());
					m.put("sslIssuedAt", s.getDomain().getSslIssuedAt());
					return m;
				});
	}

	// ------------------------------------------------------------------ V-12 flags

	public Map<String, Object> flags() {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put(DEMO_MODE, props.isDemoMode());
		return out;
	}

	public Map<String, Object> setFlag(String adminId, String name, boolean enabled, String ip, String ua) {
		if (!DEMO_MODE.equals(name)) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Unknown flag: " + name);
		}
		mongo.save(FeatureFlagDocument.builder().id(name).enabled(enabled).changedBy(adminId).changedAt(Instant.now())
				.build());
		props.setDemoMode(enabled);
		audit.logEvent("admin", adminId, null, AuditAction.ADMIN_FEATURE_FLAG_CHANGED, "flag", name, Map.of(
				"enabled", enabled), ip, ua);
		return flags();
	}

	/** Called once at start-up: a persisted flag wins over the environment default. */
	public void applyPersistedFlags() {
		FeatureFlagDocument demo = mongo.findById(DEMO_MODE, FeatureFlagDocument.class);
		if (demo != null) {
			props.setDemoMode(demo.isEnabled());
		}
	}

	private <T> Page<T> page(Query query, Pageable pageable, Class<T> type) {
		long total = mongo.count(Query.of(query).limit(-1).skip(-1), type);
		List<T> items = mongo.find(Query.of(query).with(pageable), type);
		return new PageImpl<>(items, pageable, total);
	}
}
