package com.attia.advanced_auth_api.provisioning;

import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.domain.CertificateIssuer;
import com.attia.advanced_auth_api.domain.DnsVerifier;
import com.attia.advanced_auth_api.domain.DomainProperties;
import com.attia.advanced_auth_api.domain.DomainRecords;
import com.attia.advanced_auth_api.domain.DomainService;
import com.attia.advanced_auth_api.domain.DomainDtos.Health;
import com.attia.advanced_auth_api.notification.NotificationHub;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.store.DomainValidator;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDesignRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreMemberRepository;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreUpdater;
import com.attia.advanced_auth_api.util.AppSecrets;
import com.attia.advanced_auth_api.util.PasswordGenerator;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * G-01/G-02 worker: runs the 12 steps in order, persisting each transition and every log line, so it can be resumed
 * at the first unfinished step after a failure, a cancel or a restart. Each step only reads state from Mongo and
 * writes idempotent results, so running it twice is harmless.
 */
@Component
public class ProvisioningRunner implements JobRunner {
	private static final Logger log = LoggerFactory.getLogger(ProvisioningRunner.class);
	private static final String CREDENTIALS_LABEL = "store-credentials";

	/** The job was cancelled (or took over by someone else) while a step ran: stop quietly. */
	private static final class Cancelled extends RuntimeException {
		private static final long serialVersionUID = 1L;

		private Cancelled() {
			super("cancelled", null, false, false);
		}
	}

	/** A step failed with a message safe to show to the owner. */
	private static final class StepFailure extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final String code;

		private StepFailure(String code, String message) {
			super(message);
			this.code = code;
		}
	}

	private final JobService jobs;
	private final ProvisioningProperties props;
	private final AppProperties app;
	private final StoreRepository stores;
	private final StoreUpdater updater;
	private final StoreDesignRepository designs;
	private final StoreMemberRepository members;
	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final AppSecrets secrets;
	private final DomainValidator domainValidator;
	private final DnsVerifier verifier;
	private final CertificateIssuer issuer;
	private final DomainService domains;
	private final MongoTemplate mongo;
	private final NotificationHub hub;
	private final StepFaultInjector faults;
	private final DomainProperties domainProps;

	public ProvisioningRunner(JobService jobs, ProvisioningProperties props, AppProperties app, StoreRepository stores,
			StoreUpdater updater, StoreDesignRepository designs, StoreMemberRepository members, UserRepository users,
			PasswordEncoder passwordEncoder, AppSecrets secrets, DomainValidator domainValidator, DnsVerifier verifier,
			CertificateIssuer issuer, DomainService domains, MongoTemplate mongo, NotificationHub hub,
			StepFaultInjector faults, DomainProperties domainProps) {
		this.jobs = jobs;
		this.props = props;
		this.app = app;
		this.stores = stores;
		this.updater = updater;
		this.designs = designs;
		this.members = members;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.secrets = secrets;
		this.domainValidator = domainValidator;
		this.verifier = verifier;
		this.issuer = issuer;
		this.domains = domains;
		this.mongo = mongo;
		this.hub = hub;
		this.faults = faults;
		this.domainProps = domainProps;
	}

	@Override
	public String type() {
		return JobDocument.PROVISIONING;
	}

	/** What a step sees: the job, a fresh copy of the store and the two ways to talk to the live log. */
	private final class Ctx {
		private final String jobId;
		private final boolean instant;
		private final String stepId;

		private Ctx(String jobId, boolean instant, String stepId) {
			this.jobId = jobId;
			this.instant = instant;
			this.stepId = stepId;
		}

		StoreDocument store(String storeId) {
			return stores.findById(storeId).orElseThrow(() -> new StepFailure("NOT_FOUND",
					"The store no longer exists"));
		}

		void log(String line) {
			jobs.events().emit(jobId, "log", Map.of("line", line, "level", "info", "at", Instant.now().toString()));
		}

		void warn(String line) {
			jobs.events().emit(jobId, "log", Map.of("line", line, "level", "warn", "at", Instant.now().toString()));
		}

		void sub(String line) {
			jobs.events().emit(jobId, "sub", Map.of("id", stepId, "line", line));
			jobs.stepState(jobId, ProvisioningSteps.IDS.indexOf(stepId), JobDocument.STEP_RUNNING, line);
		}

		JobDocument job() {
			return jobs.get(jobId);
		}

		void checkCancelled() {
			String state = job().getState();
			if (!JobDocument.RUNNING.equals(state) && !JobDocument.WAITING.equals(state)) {
				throw new Cancelled();
			}
		}

		void pause() {
			if (instant || props.getStepDelayMs() <= 0) {
				return;
			}
			sleep((long) (props.getStepDelayMs() * (0.85 + Math.random() * 0.35)));
			checkCancelled();
		}
	}

	@Override
	public void run(JobDocument claimed) {
		String jobId = claimed.getId();
		boolean instant = claimed.flag("instant");
		List<JobDocument.Step> steps = claimed.getSteps();
		int first = 0;
		while (first < steps.size() && JobDocument.STEP_DONE.equals(steps.get(first).getState())) {
			first++;
		}
		Ctx start = new Ctx(jobId, instant, steps.isEmpty() ? "validate" : steps.get(Math.min(first,
				steps.size() - 1)).getId());
		start.log(first == 0 ? "job.start provisioning queued" : "job.resume at step " + steps.get(first).getId());
		for (int i = first; i < steps.size(); i++) {
			JobDocument.Step step = steps.get(i);
			Ctx ctx = new Ctx(jobId, instant, step.getId());
			try {
				ctx.checkCancelled();
				jobs.stepState(jobId, i, JobDocument.STEP_RUNNING, null);
				jobs.events().emit(jobId, "step", Map.of("id", step.getId(), "state", "running", "label",
						step.getLabel()));
				faults.check(claimed.getStoreId(), step.getId());
				execute(step.getId(), claimed.getStoreId(), ctx);
				ctx.checkCancelled();
				jobs.stepState(jobId, i, JobDocument.STEP_DONE, null);
				jobs.events().emit(jobId, "step", Map.of("id", step.getId(), "state", "done", "label",
						step.getLabel()));
			} catch (Cancelled ex) {
				log.info("Provisioning job {} stopped at step {}", jobId, step.getId());
				return;
			} catch (StepFailure ex) {
				failed(jobId, i, step, ex.code, ex.getMessage());
				return;
			} catch (RuntimeException ex) {
				log.warn("Provisioning job {} failed at step {}", jobId, step.getId(), ex);
				failed(jobId, i, step, "STEP_FAILED", "Step \"" + step.getId() + "\" failed: " + ex.getMessage());
				return;
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		StoreDocument store = stores.findById(claimed.getStoreId()).orElse(null);
		result.put("storeId", claimed.getStoreId());
		result.put("status", store == null ? "unknown" : store.getStatus());
		if (jobs.finish(jobId, result)) {
			jobs.events().emit(jobId, "done", Map.of("storeId", claimed.getStoreId(), "status",
					result.get("status")));
		}
	}

	private void failed(String jobId, int index, JobDocument.Step step, String code, String message) {
		if (jobs.fail(jobId, index, step.getId(), code, message)) {
			jobs.events().emit(jobId, "step", Map.of("id", step.getId(), "state", "failed", "label",
					step.getLabel()));
			jobs.events().emit(jobId, "error", Map.of("stepId", step.getId(), "code", code, "message", message));
		}
	}

	private void execute(String stepId, String storeId, Ctx c) {
		switch (stepId) {
			case "validate" -> validate(storeId, c);
			case "workspace" -> workspace(storeId, c);
			case "design" -> design(storeId, c);
			case "pages" -> pages(storeId, c);
			case "catalog" -> catalog(storeId, c);
			case "admin-ui" -> adminUi(c);
			case "account" -> account(storeId, c);
			case "dns" -> dns(storeId, c);
			case "tls" -> tls(storeId, c);
			case "redirects" -> redirects(storeId, c);
			case "health" -> health(storeId, c);
			case "live" -> live(storeId, c);
			default -> throw new StepFailure("UNKNOWN_STEP", "Unknown step " + stepId);
		}
	}

	// ------------------------------------------------------------------ steps

	private void validate(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		if (store.getIdentity() == null || store.getIdentity().getName() == null
				|| store.getIdentity().getName().isBlank()) {
			throw new StepFailure("VALIDATION_FAILED", "The store has no name");
		}
		String mode = store.getDomain() == null ? null : store.getDomain().getMode();
		if (mode == null) {
			throw new StepFailure("VALIDATION_FAILED", "The store has no domain");
		}
		if (!"platform-subdomain".equals(mode)) {
			DomainValidator.Result result = domainValidator.validate(store.getDomain().getName());
			if (!result.valid()) {
				throw new StepFailure(result.code(), result.message());
			}
		}
		c.log("config.validate store=\"" + store.getIdentity().getName() + "\" lang="
				+ store.getIdentity().getLanguage() + " ok");
		c.pause();
		c.log("config.validate domain=" + store.getDomain().getName() + " ok");
		c.pause();
	}

	private void workspace(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		c.log("tenant.create id=" + store.getId() + " slug=" + store.getSlug());
		c.pause();
		c.log("tenant.storage provisioned (mongodb collections scoped by storeId)");
		c.pause();
	}

	private void design(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		DesignConfig design = designOf(store);
		if (design == null) {
			throw new StepFailure("DESIGN_MISSING", "The published design could not be found");
		}
		c.log("design.tokens primary=" + design.getPalette().getPrimary() + " radius=" + design.getShape().getRadius()
				+ "px");
		c.pause();
		c.log("design.fonts " + design.getTypography().getHeadingFont() + " + " + design.getTypography().getBodyFont()
				+ " bundled");
		c.pause();
	}

	private void pages(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		DesignConfig design = designOf(store);
		long enabled = design == null ? 0 : design.getSections().stream().filter(DesignConfig.Section::isEnabled)
				.count();
		c.log("layout.render sections=" + enabled + " header="
				+ (design == null ? "?" : design.getComponents().getNav()));
		c.pause();
		int pages = store.getSettings() == null ? 0 : store.getSettings().getPages().size();
		c.log("layout.pages " + (pages + 5) + " routes generated");
		c.pause();
	}

	private void catalog(String storeId, Ctx c) {
		long products = mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("deletedAt").is(null)),
				ProductDocument.class);
		long categories = mongo.count(Query.query(Criteria.where("storeId").is(storeId)), CategoryDocument.class);
		c.log("catalog.import products=" + products + " categories=" + categories);
		c.pause();
		c.log("catalog.art generated 3 views per product");
		c.pause();
	}

	private void adminUi(Ctx c) {
		c.log("admin.build modules=overview,orders,products,customers,appearance,domain,settings");
		c.pause();
		c.log("admin.seed analytics tables ready");
		c.pause();
	}

	private void account(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		JobDocument job = c.job();
		String mode = option(job, "adminMode");
		String email = option(job, "adminEmail");
		Optional<UserDocument> owner = users.findById(store.getOwnerId());
		String ownerEmail = owner.map(UserDocument::getEmail).orElse(null);
		if (store.getCredentials() == null) {
			boolean separate = mode != null && email != null && !email.isBlank() && !email.equalsIgnoreCase(ownerEmail)
					&& !users.existsByEmail(email.toLowerCase());
			StoreDocument.Credentials credentials = new StoreDocument.Credentials();
			if (separate && "generate".equals(mode)) {
				credentials.setEmail(email.toLowerCase());
				credentials.setPasswordCipher(secrets.encrypt(CREDENTIALS_LABEL, PasswordGenerator.generate(16)));
			} else if (separate) {
				credentials.setEmail(email.toLowerCase());
			} else {
				credentials.setEmail(ownerEmail);
			}
			updater.apply(storeId, new Update().set("credentials", credentials));
			store.setCredentials(credentials);
			if (!separate) {
				c.log("auth.user reuse platform account role=owner (sign in with your platform login)");
				c.pause();
				return;
			}
		}
		StoreDocument.Credentials credentials = store.getCredentials();
		if (ownerEmail != null && ownerEmail.equalsIgnoreCase(credentials.getEmail())) {
			c.log("auth.user reuse platform account role=owner (sign in with your platform login)");
			c.pause();
			return;
		}
		ensureAdminUser(store, credentials, job, c);
		c.pause();
	}

	/** Creates the separate store admin login once; safe to repeat after a crash between the two writes. */
	private void ensureAdminUser(StoreDocument store, StoreDocument.Credentials credentials, JobDocument job,
			Ctx c) {
		String email = credentials.getEmail();
		UserDocument user = users.findByEmail(email).orElse(null);
		if (user == null) {
			String hash = credentials.getPasswordCipher() != null
					? passwordEncoder.encode(secrets.decrypt(CREDENTIALS_LABEL, credentials.getPasswordCipher()))
					: option(job, "adminPasswordHash");
			if (hash == null) {
				c.warn("auth.user " + email + " has no password to set, the owner signs in with the platform account");
				return;
			}
			String name = option(job, "adminName");
			user = users.save(UserDocument.builder().email(email).fullName(name == null || name.isBlank() ? email
					: name).passwordHash(hash).role(Role.USER).emailVerified(false).build());
			c.log("auth.user create email=" + email + " role=owner");
		} else {
			c.log("auth.user exists email=" + email);
		}
		boolean member = members.findByStoreIdAndUserIdAndStatus(store.getId(), user.getId(),
				StoreMemberDocument.ACTIVE).isPresent();
		if (!member) {
			members.save(StoreMemberDocument.builder().storeId(store.getId()).userId(user.getId())
					.role(StoreRole.OWNER).status(StoreMemberDocument.ACTIVE).invitedBy(store.getOwnerId()).build());
		}
		c.log("auth.password bcrypt hash stored");
	}

	private void dns(String storeId, Ctx c) {
		StoreDocument store = domains.withToken(c.store(storeId));
		StoreDocument.Domain domain = store.getDomain();
		if (c.instant) {
			c.log("dns.skip " + domain.getName() + " (instant mode: DNS stays pending)");
			return;
		}
		String name = domain.getName();
		for (DomainRecords.Record record : DomainRecords.forDomain(domain, domainProps.recordValue())) {
			c.sub("Needs " + record.type() + " record " + record.host() + " \u2192 " + record.value());
			c.log("dns.record expect " + record.type() + " " + record.host() + " \u2192 " + record.value());
			c.pause();
		}
		updater.apply(storeId, new Update().set("domain.dnsStatus", "propagating"));
		if (c.job().flag("simulateDnsDelay") && app.isDemoFeatures()) {
			c.sub("Waiting for DNS propagation\u2026 (checking 1/" + props.getDnsAttempts() + ")");
			c.log("dns.resolve " + name + " A \u2192 NXDOMAIN (propagating)");
			jobs.setDelayNotice(c.jobId, true);
			jobs.events().emit(c.jobId, "delay-notice", Map.of("message",
					"DNS can take a while to propagate. In this demo you can skip the wait."));
			boolean skipped = waitForSkip(c);
			jobs.setDelayNotice(c.jobId, false);
			c.sub(skipped ? "Delay skipped (demo)" : "Delay elapsed");
		}
		DnsVerifier.Result result = null;
		for (int attempt = 1; attempt <= props.getDnsAttempts(); attempt++) {
			c.sub("Waiting for DNS propagation\u2026 (checking " + attempt + "/" + props.getDnsAttempts() + ")");
			result = verifier.check(name, domain.getDnsToken());
			c.log("dns.resolve " + name + " \u2192 " + result.detail());
			if (result.status() == DnsVerifier.Status.VERIFIED) {
				break;
			}
			c.pause();
		}
		boolean verified = result != null && result.status() == DnsVerifier.Status.VERIFIED;
		if (!verified && domainProps.isReal()) {
			// the owner may take hours to edit their DNS: open the store now, DomainConnector finishes the domain
			c.sub("Domain not connected yet: the store opens on its preview link and we keep checking");
			c.warn("dns.later " + name + " " + (result == null ? "" : result.detail()));
			return;
		}
		if (!verified) {
			result = waitForDns(c, name, domain.getDnsToken(), result);
		}
		updater.apply(storeId, new Update().set("domain.dnsStatus", "verified").set("domain.verifiedAt",
				Instant.now()));
		c.sub("DNS verified \u2713");
		c.log("dns.verify " + name + " ok ttl=" + DomainRecords.TTL);
	}

	/** The demo "simulate a DNS delay": waits for G-03 (or the demo timeout). Returns true when skipped. */
	private boolean waitForSkip(Ctx c) {
		if (!jobs.transition(c.jobId, List.of(JobDocument.RUNNING), JobDocument.WAITING)) {
			throw new Cancelled();
		}
		long deadline = System.currentTimeMillis() + props.getSimulatedDelayMs();
		long lastRenew = System.currentTimeMillis();
		boolean skipped = false;
		while (System.currentTimeMillis() < deadline) {
			JobDocument job = c.job();
			if (!JobDocument.WAITING.equals(job.getState())) {
				throw new Cancelled();
			}
			if (job.flag("skipWait")) {
				skipped = true;
				break;
			}
			if (System.currentTimeMillis() - lastRenew > 10_000) {
				jobs.renew(c.jobId);
				lastRenew = System.currentTimeMillis();
			}
			sleep(100);
		}
		if (!jobs.transition(c.jobId, List.of(JobDocument.WAITING), JobDocument.RUNNING)) {
			throw new Cancelled();
		}
		return skipped;
	}

	/** Real DNS that has not propagated yet: the job waits (state {@code waiting}) and keeps checking. */
	private DnsVerifier.Result waitForDns(Ctx c, String name, String token, DnsVerifier.Result last) {
		c.sub("Waiting for you to add the DNS records\u2026");
		c.warn("dns.wait " + name + " not verified yet, checking every " + props.getDnsPollMs() / 1000 + "s");
		if (!jobs.transition(c.jobId, List.of(JobDocument.RUNNING), JobDocument.WAITING)) {
			throw new Cancelled();
		}
		long deadline = System.currentTimeMillis() + props.getDnsTimeoutMinutes() * 60_000;
		DnsVerifier.Result result = last;
		while (System.currentTimeMillis() < deadline) {
			sleepRenewing(c, props.getDnsPollMs());
			JobDocument job = c.job();
			if (!JobDocument.WAITING.equals(job.getState())) {
				throw new Cancelled();
			}
			if (job.flag("skipWait") && app.isDemoFeatures()) {
				c.log("dns.skip wait skipped (demo)");
				break;
			}
			result = verifier.check(name, token);
			c.log("dns.resolve " + name + " \u2192 " + result.detail());
			if (result.status() == DnsVerifier.Status.VERIFIED) {
				break;
			}
		}
		if (!jobs.transition(c.jobId, List.of(JobDocument.WAITING), JobDocument.RUNNING)) {
			throw new Cancelled();
		}
		if (result == null || (result.status() != DnsVerifier.Status.VERIFIED && !c.job().flag("skipWait"))) {
			throw new StepFailure("DNS_TIMEOUT", "The DNS records for " + name + " were not found in time. Add them "
					+ "at your registrar and retry.");
		}
		return result;
	}

	private void sleepRenewing(Ctx c, long millis) {
		long end = System.currentTimeMillis() + millis;
		while (System.currentTimeMillis() < end) {
			sleep(Math.min(200, Math.max(1, end - System.currentTimeMillis())));
			JobDocument job = c.job();
			if (!JobDocument.WAITING.equals(job.getState()) || job.flag("skipWait")) {
				return;
			}
			jobs.renew(c.jobId);
		}
	}

	private void tls(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		if (c.instant) {
			c.log("tls.skip " + store.getDomain().getName() + " (instant mode)");
			return;
		}
		if (domainProps.isReal() && !"verified".equals(store.getDomain().getDnsStatus())) {
			c.log("tls.later " + store.getDomain().getName() + " (waits for the DNS records)");
			return;
		}
		if (!"verified".equals(store.getDomain().getDnsStatus())) {
			throw new StepFailure("DNS_NOT_VERIFIED", "The certificate needs verified DNS first");
		}
		String name = store.getDomain().getName();
		c.log("tls.order " + name + " www." + name);
		c.pause();
		CertificateIssuer.Certificate certificate;
		try {
			certificate = issuer.issue(name);
		} catch (CertificateIssuer.CertificateException ex) {
			c.warn("tls.later " + ex.getMessage() + ", we keep trying");
			return;
		}
		c.log("tls.issue CN=" + name + " issuer=" + certificate.issuer() + " ok");
		c.pause();
		updater.apply(storeId, new Update().set("domain.sslStatus", "issued").set("domain.sslIssuedAt",
				certificate.issuedAt()).set("domain.live", domainProps.isReal()));
		c.log("tls.install serial=" + certificate.serial() + " expires=90d");
		c.pause();
	}

	private void redirects(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		Update update = new Update();
		if (store.getDomain().getWwwToApex() == null) {
			update.set("domain.wwwToApex", true);
		}
		if (store.getDomain().getHttpToHttps() == null) {
			update.set("domain.httpToHttps", true);
		}
		if (!update.getUpdateObject().isEmpty()) {
			updater.apply(storeId, update);
		}
		c.log("edge.redirect www." + store.getDomain().getName() + " \u2192 " + store.getDomain().getName() + " 301");
		c.pause();
		c.log("edge.redirect http \u2192 https 308");
		c.pause();
	}

	private void health(String storeId, Ctx c) {
		StoreDocument store = domains.withToken(c.store(storeId));
		if (c.instant) {
			c.log("health.check skipped (instant mode)");
			return;
		}
		Health health = domains.checkHealth(store);
		for (String path : List.of("/", "/cart", "/checkout", "/admin")) {
			c.log("health.check GET " + path + " " + (health.http().status() == 0 ? "unreachable"
					: health.http().status() + " " + health.http().ms() + "ms"));
			c.pause();
		}
		c.log("health.dns " + health.dns() + " tls=" + (health.tls().valid() ? "valid" : "pending"));
	}

	private void live(String storeId, Ctx c) {
		StoreDocument store = c.store(storeId);
		if (!c.instant && !StoreDocument.LIVE.equals(store.getStatus())) {
			updater.apply(storeId, new Update().set("status", StoreDocument.LIVE).set("provisioning.completedAt",
					Instant.now()));
			hub.publish(storeId, "store.live", Map.of("storeId", storeId, "domain", store.getDomain().getName()));
		} else if (c.instant) {
			updater.apply(storeId, new Update().set("provisioning.completedAt", Instant.now()));
		}
		c.log("deploy.live https://" + store.getDomain().getName() + " status=healthy");
		c.pause();
	}

	// ------------------------------------------------------------------ helpers

	private DesignConfig designOf(StoreDocument store) {
		if (store.getPublishedDesignVersion() == null) {
			return null;
		}
		return designs.findByStoreIdAndVersion(store.getId(), store.getPublishedDesignVersion())
				.map(StoreDesignDocument::getConfig).orElse(null);
	}

	private static String option(JobDocument job, String key) {
		Object value = job.getOptions().get(key);
		return value instanceof String s && !s.isBlank() ? s : null;
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new Cancelled();
		}
	}
}
