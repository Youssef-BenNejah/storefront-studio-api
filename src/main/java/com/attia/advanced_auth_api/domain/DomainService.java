package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.domain.DomainDtos.Availability;
import com.attia.advanced_auth_api.domain.DomainDtos.ChangeDomainRequest;
import com.attia.advanced_auth_api.domain.DomainDtos.DomainStatus;
import com.attia.advanced_auth_api.domain.DomainDtos.Health;
import com.attia.advanced_auth_api.domain.DomainDtos.Http;
import com.attia.advanced_auth_api.domain.DomainDtos.Purchase;
import com.attia.advanced_auth_api.domain.DomainDtos.Redirects;
import com.attia.advanced_auth_api.domain.DomainDtos.RedirectsRequest;
import com.attia.advanced_auth_api.domain.DomainDtos.Tls;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.provisioning.JobDispatcher;
import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.provisioning.JobService.StepDef;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.DomainValidator;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreUpdater;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** H-02 … H-11: availability, purchase, connect/detach, records, verification, SSL, redirects and health. */
@Service
public class DomainService {
	private static final Set<String> MODES = Set.of("bought-elsewhere", "bought-through-platform");
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Map<String, Double> PRICES = Map.of("com", 12.99, "net", 14.99, "org", 13.99, "shop", 29.0,
			"store", 24.0, "online", 19.0, "tn", 30.0);

	private final StoreAccessService access;
	private final StoreRepository stores;
	private final StoreUpdater updater;
	private final DomainValidator validator;
	private final DnsVerifier verifier;
	private final JobService jobs;
	private final JobDispatcher dispatcher;
	private final AuditService audit;
	private final AppProperties app;
	private final MongoTemplate mongo;
	private final DomainProperties properties;
	private final EdgeProbe probe;

	public DomainService(StoreAccessService access, StoreRepository stores, StoreUpdater updater,
			DomainValidator validator, DnsVerifier verifier, JobService jobs, JobDispatcher dispatcher,
			AuditService audit, AppProperties app, MongoTemplate mongo, DomainProperties properties,
			EdgeProbe probe) {
		this.access = access;
		this.stores = stores;
		this.updater = updater;
		this.validator = validator;
		this.verifier = verifier;
		this.jobs = jobs;
		this.dispatcher = dispatcher;
		this.audit = audit;
		this.app = app;
		this.mongo = mongo;
		this.properties = properties;
		this.probe = probe;
	}

	public static String newToken() {
		byte[] bytes = new byte[10];
		RANDOM.nextBytes(bytes);
		return "sfs-" + HexFormat.of().formatHex(bytes);
	}

	// ------------------------------------------------------------------ H-02

	public Availability availability(String domain) {
		DomainValidator.Result result = validator.validate(domain);
		if (!result.valid()) {
			return new Availability(false, false, null, result.message(), null, null, List.of());
		}
		String name = result.domain();
		boolean free = !stores.existsByDomainKey(name);
		String tld = name.substring(name.lastIndexOf('.') + 1);
		Double price = free ? PRICES.getOrDefault(tld, 15.0) : null;
		return new Availability(true, free, name, free ? "Available" : "This domain is already taken.", price,
				free ? "USD" : null, free ? List.of() : suggestions(name));
	}

	private List<String> suggestions(String name) {
		String label = name.substring(0, name.indexOf('.'));
		Set<String> picks = new LinkedHashSet<>();
		for (String candidate : List.of(label + ".shop", label + ".store", label + "-shop.com", "get" + label + ".com",
				label + "store.com", label + ".online")) {
			if (validator.validate(candidate).valid() && !stores.existsByDomainKey(candidate)) {
				picks.add(candidate);
			}
			if (picks.size() == 4) {
				break;
			}
		}
		return new ArrayList<>(picks);
	}

	// ------------------------------------------------------------------ H-03

	public Purchase purchase(String storeId, String userId, boolean confirm, String ip, String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		StoreDocument.Domain domain = store.getDomain();
		if (domain == null || !"bought-through-platform".equals(domain.getMode())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
					"Only a domain bought through the platform can be purchased here");
		}
		if (domain.getPurchaseRef() != null) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "This domain was already purchased");
		}
		if (!app.isDemoFeatures()) {
			throw new ApiException(HttpStatus.PAYMENT_REQUIRED, ErrorCode.PAYMENT_REQUIRED,
					"No payment provider is configured, the domain cannot be purchased yet");
		}
		if (!confirm) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.VALIDATION_FAILED,
					"The purchase must be confirmed", List.of(new FieldIssue("confirm", "must be true")));
		}
		String tld = domain.getName().substring(domain.getName().lastIndexOf('.') + 1);
		double amount = PRICES.getOrDefault(tld, 15.0);
		Instant now = Instant.now();
		String orderId = "DEMO-" + HexFormat.of().formatHex(randomBytes(5)).toUpperCase();
		updater.apply(storeId, new Update().set("domain.purchaseRef", orderId).set("domain.purchasedAt", now));
		audit.logStore(userId, storeId, storeId, AuditAction.DOMAIN_PURCHASED, ip, userAgent);
		return new Purchase(orderId, domain.getName(), amount, "USD", "paid", true, now);
	}

	private static byte[] randomBytes(int n) {
		byte[] bytes = new byte[n];
		RANDOM.nextBytes(bytes);
		return bytes;
	}

	// ------------------------------------------------------------------ H-04 / H-06

	public DomainStatus status(String storeId, String userId, StoreRole minimum) {
		StoreDocument store = access.require(storeId, userId, minimum).store();
		return view(withToken(store));
	}

	public DomainStatus view(StoreDocument store) {
		StoreDocument.Domain d = store.getDomain();
		return new DomainStatus(d.getName(), d.getMode(), d.getRegistrar(), d.getDnsStatus(), d.getSslStatus(),
				DomainRecords.forDomain(d, properties.recordValue()), d.getVerifiedAt(), d.getSslIssuedAt(),
				redirects(d), d.getPurchaseRef() != null, d.isServedLive(), d.getDetail(), d.getCheckedAt(), null);
	}

	public List<DomainRecords.Record> records(String storeId, String userId) {
		return DomainRecords.forDomain(withToken(access.require(storeId, userId, StoreRole.MANAGER).store())
				.getDomain(), properties.recordValue());
	}

	/** Stores created before phase 5 (and the demo seed) have no ownership token yet: make one on first use. */
	public StoreDocument withToken(StoreDocument store) {
		if (store.getDomain() != null && store.getDomain().getDnsToken() == null) {
			String token = newToken();
			updater.apply(store.getId(), new Update().set("domain.dnsToken", token));
			store.getDomain().setDnsToken(token);
		}
		return store;
	}

	private static Redirects redirects(StoreDocument.Domain d) {
		return new Redirects(!Boolean.FALSE.equals(d.getWwwToApex()), !Boolean.FALSE.equals(d.getHttpToHttps()));
	}

	// ------------------------------------------------------------------ H-05

	public DomainStatus change(String storeId, String userId, ChangeDomainRequest request, String ip,
			String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		if (StoreDocument.PROVISIONING.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"The store is still being provisioned, wait until it is live");
		}
		List<FieldIssue> errors = new ArrayList<>();
		DomainValidator.Result result = validator.validate(request == null ? null : request.getName());
		if (!result.valid()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, result.code(), result.message(),
					List.of(new FieldIssue("name", result.message())));
		}
		String mode = request.getMode() == null ? store.getDomain().getMode() : request.getMode();
		if (!MODES.contains(mode)) {
			errors.add(new FieldIssue("mode", "must be bought-elsewhere or bought-through-platform"));
		}
		if (request.getRegistrar() != null && request.getRegistrar().length() > 80) {
			errors.add(new FieldIssue("registrar", "is too long"));
		}
		if (!errors.isEmpty()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.VALIDATION_FAILED, "Invalid domain",
					errors);
		}
		String name = result.domain();
		StoreDocument other = stores.findByDomainKey(name).orElse(null);
		if (other != null && !other.getId().equals(storeId)) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.DOMAIN_TAKEN,
					"This domain is already connected to another store");
		}
		Update update = new Update().set("domain.name", name).set("domain.mode", mode)
				.set("domain.registrar", request.getRegistrar()).set("domainKey", name)
				.set("domain.dnsStatus", "pending").set("domain.sslStatus", "pending")
				.set("domain.dnsToken", newToken()).unset("domain.verifiedAt").unset("domain.sslIssuedAt")
				.unset("domain.purchaseRef").unset("domain.purchasedAt").unset("domain.live").unset("domain.detail")
				.unset("domain.checkedAt");
		try {
			updater.apply(storeId, update);
		} catch (DuplicateKeyException ex) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.DOMAIN_TAKEN,
					"This domain is already connected to another store");
		}
		audit.logStore(userId, storeId, storeId, AuditAction.DOMAIN_CHANGED, ip, userAgent);
		String jobId = startVerification(storeId, userId).getId();
		return view(stores.findById(storeId).orElseThrow()).withJob(jobId);
	}

	// ------------------------------------------------------------------ H-07 / H-08

	public JobDocument verify(String storeId, String userId) {
		access.require(storeId, userId, StoreRole.OWNER);
		return startVerification(storeId, userId);
	}

	private JobDocument startVerification(String storeId, String userId) {
		JobDocument active = activeJob(storeId, JobDocument.DNS_VERIFY);
		if (active != null) {
			return active;
		}
		JobDocument job = jobs.create(storeId, JobDocument.DNS_VERIFY, userId,
				List.of(new StepDef("lookup", "Looking up your DNS records")), Map.of());
		dispatcher.submit(job.getId());
		return job;
	}

	public JobDocument requestSsl(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		if (!"verified".equals(store.getDomain().getDnsStatus())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.DNS_NOT_VERIFIED,
					"The domain's DNS must be verified before a certificate can be issued");
		}
		boolean issued = "issued".equals(store.getDomain().getSslStatus());
		// a certificate from the simulation does not count once real ones are available
		if (issued && (!properties.isReal() || store.getDomain().isServedLive())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "A certificate was already issued");
		}
		JobDocument active = activeJob(storeId, JobDocument.SSL);
		if (active != null) {
			return active;
		}
		JobDocument job = jobs.create(storeId, JobDocument.SSL, userId,
				List.of(new StepDef("order", "Ordering the certificate"),
						new StepDef("issue", "Issuing and installing it")), Map.of());
		dispatcher.submit(job.getId());
		return job;
	}

	private JobDocument activeJob(String storeId, String type) {
		return mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("type").is(type).and("state")
				.in(JobDocument.QUEUED, JobDocument.RUNNING, JobDocument.WAITING)), JobDocument.class);
	}

	// ------------------------------------------------------------------ H-09 / H-10

	public DomainStatus detach(String storeId, String userId, String ip, String userAgent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		if (StoreDocument.PROVISIONING.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
					"The store is still being provisioned, wait until it is live");
		}
		String platformName = store.getSlug() + "." + DomainRecords.PLATFORM_DOMAIN;
		Instant now = Instant.now();
		updater.apply(storeId, new Update().set("domain.name", platformName).set("domainKey", platformName)
				.set("domain.mode", "platform-subdomain").unset("domain.registrar").set("domain.dnsStatus", "verified")
				.set("domain.sslStatus", "issued").set("domain.verifiedAt", now).set("domain.sslIssuedAt", now)
				.unset("domain.purchaseRef").unset("domain.purchasedAt").unset("domain.live").unset("domain.detail")
				.unset("domain.checkedAt"));
		audit.logStore(userId, storeId, storeId, AuditAction.DOMAIN_CHANGED, ip, userAgent);
		return view(stores.findById(storeId).orElseThrow());
	}

	public Redirects redirects(String storeId, String userId, RedirectsRequest request) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		if (request == null || (request.getWwwToApex() == null && request.getHttpToHttps() == null)) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.VALIDATION_FAILED,
					"Send wwwToApex and/or httpToHttps");
		}
		Update update = new Update();
		if (request.getWwwToApex() != null) {
			update.set("domain.wwwToApex", request.getWwwToApex());
		}
		if (request.getHttpToHttps() != null) {
			update.set("domain.httpToHttps", request.getHttpToHttps());
		}
		updater.apply(storeId, update);
		return redirects(stores.findById(store.getId()).orElseThrow().getDomain());
	}

	// ------------------------------------------------------------------ H-11

	public Health health(String storeId, String userId) {
		StoreDocument store = withToken(access.require(storeId, userId, StoreRole.MANAGER).store());
		return checkHealth(store);
	}

	public Health checkHealth(StoreDocument store) {
		StoreDocument.Domain d = store.getDomain();
		DnsVerifier.Result dns = verifier.check(d.getName(), d.getDnsToken());
		String dnsState = switch (dns.status()) {
			case VERIFIED -> "ok";
			case PROPAGATING -> "propagating";
			default -> "pending";
		};
		if (properties.isReal()) {
			return edgeHealth(d.getName(), dnsState, dns.detail());
		}
		boolean tlsValid = "issued".equals(d.getSslStatus());
		Instant expires = tlsValid && d.getSslIssuedAt() != null ? d.getSslIssuedAt().plus(Duration.ofDays(90)) : null;
		Tls tls = new Tls(tlsValid, expires, tlsValid ? "Let's Encrypt R11 (simulated)" : null);
		return new Health(dnsState, tls, probeHttp(tlsValid), dns.detail(), Instant.now());
	}

	private Health edgeHealth(String domain, String dnsState, String detail) {
		try {
			EdgeProbe.Seen seen = probe.look(domain, 10_000);
			return new Health(dnsState, new Tls(true, seen.expiresAt(), seen.issuer()),
					new Http(seen.status(), seen.ms()), detail, Instant.now());
		} catch (IOException ex) {
			return new Health(dnsState, new Tls(false, null, null), new Http(0, 0), detail, Instant.now());
		}
	}

	/** Without a server address there is nothing to call: only the demo reports a (simulated) answer. */
	private Http probeHttp(boolean tlsValid) {
		return app.isDemoFeatures() && tlsValid ? new Http(200, 38) : new Http(0, 0);
	}
}
