package com.attia.advanced_auth_api.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.domain.DemoDnsVerifier;
import com.attia.advanced_auth_api.domain.DnsVerifier;
import com.attia.advanced_auth_api.domain.DomainConnector;
import com.attia.advanced_auth_api.domain.DomainProperties;
import com.attia.advanced_auth_api.domain.StoreLinks;
import com.attia.advanced_auth_api.service.LoggingMailService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreMemberRepository;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Phase 5 contract: provisioning jobs (12 steps, SSE, retry, cancel, restart), domains, one-time credentials and the
 * ZIP export. The DNS lookup is replaced by a fake the tests flip by hand.
 */
@Import(Phase5ApiIT.FakeDns.class)
@TestPropertySource(properties = {"provisioning.step-delay-ms=60", "provisioning.dns-poll-ms=40",
		"provisioning.dns-attempts=2", "provisioning.simulated-delay-ms=20000", "provisioning.sweep-ms=3600000",
		"export.cleanup-ms=3600000"})
class Phase5ApiIT extends IntegrationTestBase {
	/** A DNS resolver the test controls: it answers {@code status} for every domain. */
	static class ControllableDns implements DnsVerifier {
		final AtomicReference<Status> status = new AtomicReference<>(Status.VERIFIED);

		@Override
		public Result check(String domain, String dnsToken) {
			return new Result(status.get(), "fake " + status.get());
		}
	}

	@TestConfiguration
	static class FakeDns {
		@Bean
		@Primary
		ControllableDns fakeDnsVerifier() {
			return new ControllableDns();
		}
	}

	@Autowired
	private DesignPresets presets;
	@Autowired
	private MongoTemplate mongo;
	@Autowired
	private StoreMemberRepository members;
	@Autowired
	private ControllableDns dns;
	@Autowired
	private StepFaultInjector faults;
	@Autowired
	private JobService jobs;
	@Autowired
	private JobDispatcher dispatcher;
	@Autowired
	private AppProperties app;
	@Autowired
	private LoggingMailService mail;
	@Autowired
	private DomainProperties domainProps;
	@Autowired
	private DomainConnector connector;
	@Autowired
	private StoreLinks links;
	@Autowired
	private StoreRepository storeRepository;

	private record Shop(Account owner, String id, String jobId, String domain, String status) {
		String admin() {
			return "/api/v1/stores/" + id;
		}
	}

	// ------------------------------------------------------------------ helpers

	private Shop shop(ObjectNode admin, boolean instant, String mode) throws Exception {
		ObjectNode body = mapper.createObjectNode();
		ObjectNode identity = body.putObject("identity");
		identity.put("name", "Atelier " + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
		identity.put("slogan", "Rare botanicals");
		identity.put("description", "An independent studio.");
		identity.put("logoMode", "generated-monogram");
		identity.put("businessType", "perfume-beauty");
		identity.put("language", "en");
		identity.put("currency", "USD");
		identity.put("country", "France");
		identity.put("email", "hello@example.com");
		identity.put("phone", "+33 1 84 80 20 20");
		identity.putObject("socials");
		String domain = "shop" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ".com";
		ObjectNode domainNode = body.putObject("domain");
		domainNode.put("name", domain);
		domainNode.put("mode", mode);
		domainNode.put("registrar", "Cloudflare");
		body.set("design", mapper.valueToTree(presets.createDefaultDesign("perfume-beauty", "en", 4121)));
		body.put("productCount", 8);
		if (admin != null) {
			body.set("admin", admin);
		}
		Account owner = registerAndLogin();
		MockHttpServletRequestBuilder post = post("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body));
		if (instant) {
			post.header("X-Provisioning-Mode", "instant");
		}
		MvcResult created = mockMvc.perform(post).andExpect(status().isAccepted()).andReturn();
		JsonNode data = json(created).at("/data");
		return new Shop(owner, data.at("/store/id").asText(), data.at("/jobId").asText(), domain,
				data.at("/store/status").asText());
	}

	private Shop shop() throws Exception {
		return shop(null, false, "bought-elsewhere");
	}

	private ObjectNode adminInput(String email, String mode, String password) {
		ObjectNode admin = mapper.createObjectNode();
		admin.put("email", email);
		admin.put("fullName", "Alex Admin");
		admin.put("passwordMode", mode);
		if (password != null) {
			admin.put("password", password);
		}
		return admin;
	}

	private ResultActions send(MockHttpServletRequestBuilder request, Account account, Object body) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, bearer(account));
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
		}
		return mockMvc.perform(request);
	}

	private JsonNode data(ResultActions actions) throws Exception {
		return json(actions.andReturn()).at("/data");
	}

	private Account member(Shop shop, StoreRole role) throws Exception {
		Account account = registerAndLogin();
		members.save(StoreMemberDocument.builder().storeId(shop.id()).userId(account.id()).role(role).build());
		return account;
	}

	private JsonNode provisioning(Shop shop) throws Exception {
		return data(send(get(shop.admin() + "/provisioning"), shop.owner(), null).andExpect(status().isOk()));
	}

	/** Polls G-01 until the job reaches one of the states. */
	private JsonNode await(Shop shop, String... states) throws Exception {
		long deadline = System.currentTimeMillis() + 30_000;
		JsonNode view = provisioning(shop);
		while (System.currentTimeMillis() < deadline) {
			for (String state : states) {
				if (state.equals(view.at("/state").asText())) {
					return view;
				}
			}
			Thread.sleep(40);
			view = provisioning(shop);
		}
		throw new AssertionError("Job stayed " + view.at("/state").asText() + " (wanted " + List.of(states) + "): "
				+ view);
	}

	private JsonNode awaitJob(Account account, String jobId) throws Exception {
		long deadline = System.currentTimeMillis() + 30_000;
		JsonNode job = null;
		while (System.currentTimeMillis() < deadline) {
			job = data(send(get("/api/v1/jobs/" + jobId), account, null).andExpect(status().isOk()));
			String state = job.at("/state").asText();
			if (state.equals("done") || state.equals("failed") || state.equals("cancelled")) {
				return job;
			}
			Thread.sleep(40);
		}
		throw new AssertionError("Job never finished: " + job);
	}

	private JsonNode store(Shop shop) throws Exception {
		return data(send(get(shop.admin()), shop.owner(), null).andExpect(status().isOk()));
	}

	private static List<String> stepIds(JsonNode view) {
		List<String> ids = new ArrayList<>();
		view.at("/steps").forEach(s -> ids.add(s.at("/id").asText()));
		return ids;
	}

	private static List<String> sseValues(String sse, String prefix) {
		List<String> out = new ArrayList<>();
		for (String line : sse.split("\\R")) {
			if (line.startsWith(prefix)) {
				out.add(line.substring(prefix.length()).trim());
			}
		}
		return out;
	}

	private String stream(Shop shop, String lastEventId) throws Exception {
		MockHttpServletRequestBuilder request = get(shop.admin() + "/provisioning/stream")
				.header(HttpHeaders.AUTHORIZATION, bearer(shop.owner())).accept(MediaType.TEXT_EVENT_STREAM);
		if (lastEventId != null) {
			request.header("Last-Event-ID", lastEventId);
		}
		return mockMvc.perform(request).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	// ------------------------------------------------------------------ F-01 + G: the 12 steps

	@Test
	void jobRunsAllTwelveStepsInOrderAndTheStoreGoesLive() throws Exception {
		Shop shop = shop();
		assertThat(shop.status()).isEqualTo("provisioning");
		assertThat(shop.jobId()).isNotBlank();
		assertThat(store(shop).at("/status").asText()).isIn("provisioning", "live");

		JsonNode view = await(shop, "done");
		assertThat(stepIds(view)).containsExactly("validate", "workspace", "design", "pages", "catalog", "admin-ui",
				"account", "dns", "tls", "redirects", "health", "live");
		view.at("/steps").forEach(s -> assertThat(s.at("/state").asText()).isEqualTo("done"));
		assertThat(view.at("/jobId").asText()).isEqualTo(shop.jobId());
		assertThat(view.at("/blueprint/productCount").asInt()).isEqualTo(8);
		assertThat(view.at("/blueprint/paletteSwatches").size()).isGreaterThan(2);
		assertThat(view.at("/blueprint/sections").size()).isGreaterThan(5);
		String log = view.at("/logTail").toString();
		assertThat(log).contains("dns.verify").contains("tls.issue").contains("deploy.live");

		JsonNode store = store(shop);
		assertThat(store.at("/status").asText()).isEqualTo("live");
		assertThat(store.at("/domain/dnsStatus").asText()).isEqualTo("verified");
		assertThat(store.at("/domain/sslStatus").asText()).isEqualTo("issued");

		// G-06: the generic poll says the same
		JsonNode job = awaitJob(shop.owner(), shop.jobId());
		assertThat(job.at("/state").asText()).isEqualTo("done");
		assertThat(job.at("/type").asText()).isEqualTo("provisioning");
		assertThat(job.at("/result/status").asText()).isEqualTo("live");

		// the public storefront only opens once the store is live
		mockMvc.perform(get("/api/v1/public/stores/" + shop.id() + "/config")).andExpect(status().isOk());
	}

	@Test
	void aStoreIsNotPublicWhileItProvisionsAndTheInstantHeaderKeepsTheOldFlow() throws Exception {
		Shop slow = shop();
		mockMvc.perform(get("/api/v1/public/stores/" + slow.id() + "/config")).andExpect(status().isNotFound());
		await(slow, "done");

		Shop instant = shop(null, true, "bought-elsewhere");
		assertThat(instant.status()).isEqualTo("live");
		JsonNode store = store(instant);
		assertThat(store.at("/status").asText()).isEqualTo("live");
		assertThat(store.at("/domain/dnsStatus").asText()).isEqualTo("pending");
		assertThat(provisioning(instant).at("/state").asText()).isEqualTo("done");
	}

	@Test
	void waitsInTheWaitingStateWhileDnsIsMissingThenContinues() throws Exception {
		dns.status.set(DnsVerifier.Status.PENDING);
		try {
			Shop shop = shop();
			JsonNode waiting = await(shop, "waiting");
			assertThat(waiting.at("/steps/7/id").asText()).isEqualTo("dns");
			assertThat(store(shop).at("/domain/dnsStatus").asText()).isEqualTo("propagating");
			assertThat(store(shop).at("/status").asText()).isEqualTo("provisioning");
			dns.status.set(DnsVerifier.Status.VERIFIED);
			await(shop, "done");
			assertThat(store(shop).at("/domain/dnsStatus").asText()).isEqualTo("verified");
		} finally {
			dns.status.set(DnsVerifier.Status.VERIFIED);
		}
	}

	// ------------------------------------------------------------------ failure, retry, cancel, restart

	@Test
	void failureAtAStepThenRetryResumesAtThatStep() throws Exception {
		Shop shop = shop();
		faults.failOnce(shop.id(), "catalog");
		JsonNode failed = await(shop, "failed");
		assertThat(failed.at("/error/stepId").asText()).isEqualTo("catalog");
		assertThat(failed.at("/error/code").asText()).isEqualTo("STEP_FAILED");
		assertThat(failed.at("/steps/3/state").asText()).isEqualTo("done");
		assertThat(failed.at("/steps/4/state").asText()).isEqualTo("failed");
		assertThat(failed.at("/steps/5/state").asText()).isEqualTo("pending");
		assertThat(store(shop).at("/status").asText()).isEqualTo("provisioning");

		JsonNode retried = data(send(post(shop.admin() + "/provisioning/retry"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(retried.at("/jobId").asText()).isEqualTo(shop.jobId());
		JsonNode done = await(shop, "done");
		done.at("/steps").forEach(s -> assertThat(s.at("/state").asText()).isEqualTo("done"));

		// steps 1-4 were not run a second time: their log lines exist exactly once
		String sse = stream(shop, null);
		assertThat(sseValues(sse, "data:").stream().filter(d -> d.contains("config.validate store=")).count())
				.isEqualTo(1);
		assertThat(sse).contains("job.resume at step catalog");
		assertThat(store(shop).at("/status").asText()).isEqualTo("live");

		// a finished job cannot be retried or cancelled
		send(post(shop.admin() + "/provisioning/retry"), shop.owner(), null).andExpect(status().isConflict());
		send(post(shop.admin() + "/provisioning/cancel"), shop.owner(), null).andExpect(status().isConflict());
	}

	@Test
	void cancelStopsTheJobAndItCanBeRetriedLater() throws Exception {
		Shop shop = shop();
		JsonNode cancelled = data(send(post(shop.admin() + "/provisioning/cancel"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(cancelled.at("/state").asText()).isEqualTo("cancelled");
		Thread.sleep(600);
		JsonNode still = provisioning(shop);
		assertThat(still.at("/state").asText()).isEqualTo("cancelled");
		assertThat(store(shop).at("/status").asText()).isEqualTo("provisioning");
		long notDone = 0;
		for (JsonNode step : still.at("/steps")) {
			if (!"done".equals(step.at("/state").asText())) {
				notDone++;
			}
		}
		assertThat(notDone).isGreaterThan(0);
		send(post(shop.admin() + "/provisioning/cancel"), shop.owner(), null).andExpect(status().isConflict());

		send(post(shop.admin() + "/provisioning/retry"), shop.owner(), null).andExpect(status().isOk());
		await(shop, "done");
		assertThat(store(shop).at("/status").asText()).isEqualTo("live");
	}

	@Test
	void aJobWhoseWorkerDiedIsResumedAtItsFirstUnfinishedStep() throws Exception {
		Shop shop = shop(null, true, "bought-elsewhere");
		StoreDocument store = mongo.findById(shop.id(), StoreDocument.class);
		JobDocument orphan = jobs.create(shop.id(), JobDocument.PROVISIONING, shop.owner().id(),
				ProvisioningSteps.definitions(store, 8, 6), Map.of("instant", true));
		// as if a worker finished three steps, wrote its lease and then the process was killed
		Update update = new Update().set("state", JobDocument.RUNNING).set("leaseUntil",
				Instant.now().minusSeconds(120));
		for (int i = 0; i < 3; i++) {
			update.set("steps." + i + ".state", JobDocument.STEP_DONE);
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(orphan.getId())), update, JobDocument.class);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(shop.id())),
				new Update().set("provisioning.jobId", orphan.getId()), StoreDocument.class);

		dispatcher.sweep();

		JsonNode view = await(shop, "done");
		assertThat(view.at("/jobId").asText()).isEqualTo(orphan.getId());
		String sse = stream(shop, null);
		assertThat(sse).contains("job.resume at step pages").doesNotContain("config.validate store=");
	}

	// ------------------------------------------------------------------ SSE

	@Test
	void sseEmitsStepLogAndDoneAndResumesWithLastEventId() throws Exception {
		Shop shop = shop();
		// live: the stream is open while the job runs
		MvcResult live = mockMvc.perform(get(shop.admin() + "/provisioning/stream")
				.header(HttpHeaders.AUTHORIZATION, bearer(shop.owner())).accept(MediaType.TEXT_EVENT_STREAM))
				.andExpect(request().asyncStarted()).andReturn();
		long deadline = System.currentTimeMillis() + 30_000;
		while (!live.getResponse().getContentAsString().contains("event:done")
				&& System.currentTimeMillis() < deadline) {
			Thread.sleep(50);
		}
		String sse = live.getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(sse).contains("event:step").contains("event:log").contains("event:sub").contains("event:done");
		List<Long> ids = sseValues(sse, "id:").stream().map(Long::parseLong).toList();
		assertThat(ids).isSorted().doesNotHaveDuplicates();
		assertThat(sseValues(sse, "data:").stream().filter(d -> d.contains("\"id\":\"validate\"")
				&& d.contains("\"state\":\"running\"")).count()).isEqualTo(1);

		// reconnect from the middle: only the missed events come back, in order, ending with done
		long middle = ids.get(ids.size() / 2);
		String resumed = stream(shop, String.valueOf(middle));
		List<Long> resumedIds = sseValues(resumed, "id:").stream().map(Long::parseLong).toList();
		assertThat(resumedIds).isNotEmpty().allMatch(id -> id > middle);
		assertThat(resumedIds).isEqualTo(ids.stream().filter(id -> id > middle).toList());
		assertThat(resumed).contains("event:done");

		// resuming past the end of a finished job gives an empty, closed stream
		assertThat(stream(shop, String.valueOf(ids.get(ids.size() - 1)))).doesNotContain("event:");
		// the query-string form (for clients that cannot set the header)
		String viaQuery = mockMvc.perform(get(shop.admin() + "/provisioning/stream")
				.param("lastEventId", String.valueOf(middle)).header(HttpHeaders.AUTHORIZATION, bearer(shop.owner()))
				.accept(MediaType.TEXT_EVENT_STREAM)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(viaQuery).isEqualTo(resumed);
		// the stream needs a sign-in
		mockMvc.perform(get(shop.admin() + "/provisioning/stream")).andExpect(status().isUnauthorized());
	}

	@Test
	void demoOptionsSimulateADnsDelayAndSkipWaitEndsIt() throws Exception {
		Shop shop = shop();
		JsonNode options = data(send(post(shop.admin() + "/provisioning/options"), shop.owner(),
				mapper.createObjectNode().put("simulateDnsDelay", true)).andExpect(status().isOk()));
		assertThat(options.at("/simulateDnsDelay").asBoolean()).isTrue();
		JsonNode waiting = await(shop, "waiting");
		assertThat(waiting.at("/delayNotice").asBoolean()).isTrue();
		send(post(shop.admin() + "/provisioning/skip-wait"), shop.owner(), null).andExpect(status().isOk());
		JsonNode done = await(shop, "done");
		assertThat(done.has("delayNotice") && done.at("/delayNotice").asBoolean()).isFalse();
		String sse = stream(shop, null);
		assertThat(sse).contains("event:delay-notice").contains("Delay skipped (demo)");
		// options cannot change once the job is over
		send(post(shop.admin() + "/provisioning/options"), shop.owner(),
				mapper.createObjectNode().put("simulateDnsDelay", false)).andExpect(status().isConflict());
	}

	@Test
	void skipWaitAndOptionsAreRefusedOutsideDemoMode() throws Exception {
		Shop shop = shop();
		String env = app.getEnv();
		boolean demo = app.isDemoMode();
		app.setEnv("prod");
		app.setDemoMode(false);
		try {
			send(post(shop.admin() + "/provisioning/skip-wait"), shop.owner(), null)
					.andExpect(status().isForbidden());
			send(post(shop.admin() + "/provisioning/options"), shop.owner(),
					mapper.createObjectNode().put("simulateDnsDelay", true)).andExpect(status().isForbidden());
		} finally {
			app.setEnv(env);
			app.setDemoMode(demo);
		}
		await(shop, "done");
	}

	@Test
	void provisioningRoutesAreOwnerOnlyAndHideTheStoreFromStrangers() throws Exception {
		Shop shop = shop();
		Account manager = member(shop, StoreRole.MANAGER);
		Account stranger = registerAndLogin();
		send(get(shop.admin() + "/provisioning"), manager, null).andExpect(status().isForbidden());
		send(post(shop.admin() + "/provisioning/retry"), manager, null).andExpect(status().isForbidden());
		send(post(shop.admin() + "/provisioning/cancel"), manager, null).andExpect(status().isForbidden());
		send(get("/api/v1/jobs/" + shop.jobId()), manager, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/provisioning"), stranger, null).andExpect(status().isNotFound());
		send(get("/api/v1/jobs/" + shop.jobId()), stranger, null).andExpect(status().isNotFound());
		send(get("/api/v1/jobs/" + "0".repeat(24)), shop.owner(), null).andExpect(status().isNotFound());
		mockMvc.perform(get(shop.admin() + "/provisioning")).andExpect(status().isUnauthorized());
		await(shop, "done");
	}

	@Test
	void creatingTheSameStoreTwiceWithTheSameKeyReturnsTheSameJob() throws Exception {
		Account owner = registerAndLogin();
		ObjectNode body = mapper.createObjectNode();
		ObjectNode identity = body.putObject("identity");
		identity.put("name", "Atelier Idem " + UUID.randomUUID().toString().substring(0, 6));
		identity.put("slogan", "x");
		identity.put("description", "x");
		identity.put("logoMode", "generated-monogram");
		identity.put("businessType", "perfume-beauty");
		identity.put("language", "en");
		identity.put("currency", "USD");
		identity.put("country", "France");
		identity.put("email", "hello@example.com");
		identity.put("phone", "+33 1 84 80 20 20");
		identity.putObject("socials");
		body.putObject("domain").put("name", "idem" + UUID.randomUUID().toString().substring(0, 8) + ".com")
				.put("mode", "bought-elsewhere");
		body.set("design", mapper.valueToTree(presets.createDefaultDesign("perfume-beauty", "en", 4121)));
		body.put("productCount", 0);
		String key = UUID.randomUUID().toString();
		JsonNode first = json(mockMvc.perform(post("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isAccepted()).andReturn());
		JsonNode second = json(mockMvc.perform(post("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isAccepted()).andReturn());
		assertThat(second.at("/data/jobId").asText()).isEqualTo(first.at("/data/jobId").asText()).isNotBlank();
		assertThat(second.at("/data/store/id").asText()).isEqualTo(first.at("/data/store/id").asText());
	}

	// ------------------------------------------------------------------ credentials (I-01 … I-04)

	@Test
	void credentialsAreRevealedExactlyOnceAndNeverStoredAfterwards() throws Exception {
		String adminEmail = "admin-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
		Shop shop = shop(adminInput(adminEmail, "generate", null), false, "bought-elsewhere");
		await(shop, "done");

		JsonNode success = data(send(get(shop.admin() + "/success"), shop.owner(), null).andExpect(status().isOk()));
		assertThat(success.at("/credentials/available").asBoolean()).isTrue();
		assertThat(success.at("/credentials/email").asText()).isEqualTo(adminEmail);
		assertThat(success.at("/storeUrl").asText()).isEqualTo("https://" + shop.domain());
		assertThat(success.at("/adminUrl").asText()).isEqualTo("https://" + shop.domain() + "/admin");
		assertThat(success.at("/qr/svg").asText()).startsWith("<svg");
		assertThat(success.at("/qr/pngUrl").asText()).contains("/qr?format=png");
		assertThat(success.at("/nextSteps").size()).isGreaterThan(2);
		assertThat(success.at("/domain/dnsStatus").asText()).isEqualTo("verified");
		assertThat(success.at("/domain/records").size()).isEqualTo(2);

		Account manager = member(shop, StoreRole.MANAGER);
		send(post(shop.admin() + "/credentials/reveal"), manager, null).andExpect(status().isForbidden());

		JsonNode revealed = data(send(post(shop.admin() + "/credentials/reveal"), shop.owner(), null)
				.andExpect(status().isOk()));
		String password = revealed.at("/temporaryPassword").asText();
		assertThat(revealed.at("/email").asText()).isEqualTo(adminEmail);
		assertThat(password).matches("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[\\W_]).{12,}$");
		// the generated login really works and is an owner of this store
		Account admin = new Account("", adminEmail, login(adminEmail, password));
		assertThat(data(send(get(shop.admin()), admin, null)).at("/role").asText()).isEqualTo("OWNER");

		// the second reveal is gone for good
		MvcResult again = send(post(shop.admin() + "/credentials/reveal"), shop.owner(), null)
				.andExpect(status().isGone()).andReturn();
		assertThat(json(again).at("/code").asText()).isEqualTo("ALREADY_REVEALED");
		assertThat(again.getResponse().getContentAsString()).doesNotContain(password);
		assertThat(data(send(get(shop.admin() + "/success"), shop.owner(), null)).at("/credentials/available")
				.asBoolean()).isFalse();
		StoreDocument stored = mongo.findById(shop.id(), StoreDocument.class);
		assertThat(stored.getCredentials().getPasswordCipher()).isNull();
		assertThat(stored.getCredentials().getRevealedAt()).isNotNull();
		assertThat(mongo.findAll(org.bson.Document.class, "stores").toString()).doesNotContain(password);

		// "I saved it"
		send(post(shop.admin() + "/credentials/acknowledge"), shop.owner(), null).andExpect(status().isNoContent());
		assertThat(data(send(get(shop.admin() + "/success"), shop.owner(), null)).at("/credentials/acknowledged")
				.asBoolean()).isTrue();
	}

	@Test
	void concurrentRevealsHandTheSecretToOneCallerOnly() throws Exception {
		Shop shop = shop(adminInput("race-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
				"generate", null), false, "bought-elsewhere");
		await(shop, "done");
		List<Integer> codes = java.util.Collections.synchronizedList(new ArrayList<>());
		List<Thread> threads = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			Thread t = new Thread(() -> {
				try {
					codes.add(send(post(shop.admin() + "/credentials/reveal"), shop.owner(), null).andReturn()
							.getResponse().getStatus());
				} catch (Exception ex) {
					codes.add(-1);
				}
			});
			threads.add(t);
			t.start();
		}
		for (Thread t : threads) {
			t.join();
		}
		assertThat(codes.stream().filter(c -> c == 200).count()).isEqualTo(1);
		assertThat(codes.stream().filter(c -> c == 410).count()).isEqualTo(5);
	}

	@Test
	void ownPasswordAndPlatformAccountModesNeverHaveATemporaryPassword() throws Exception {
		// a weak password is refused before anything is created
		ObjectNode weak = mapper.createObjectNode();
		weak.set("admin", adminInput("weak-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com", "own",
				"short"));
		Account owner = registerAndLogin();
		ObjectNode body = mapper.createObjectNode();
		body.putObject("identity").put("name", "Weak Admin Shop").put("businessType", "perfume-beauty")
				.put("language", "en").put("currency", "USD").put("email", "w@example.com");
		body.putObject("domain").put("name", "weak" + UUID.randomUUID().toString().substring(0, 8) + ".com")
				.put("mode", "bought-elsewhere");
		body.set("design", mapper.valueToTree(presets.createDefaultDesign("perfume-beauty", "en", 4121)));
		body.put("productCount", 0);
		body.set("admin", weak.get("admin"));
		MvcResult refused = mockMvc.perform(post("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andReturn();
		assertThat(refused.getResponse().getStatus()).isEqualTo(400);
		assertThat(refused.getResponse().getContentAsString()).contains("admin.password");

		String email = "own-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
		String chosen = "Chosen-Pass-2026!";
		Shop mine = shop(adminInput(email, "own", chosen), false, "bought-elsewhere");
		await(mine, "done");
		assertThat(data(send(get(mine.admin() + "/success"), mine.owner(), null)).at("/credentials/available")
				.asBoolean()).isFalse();
		send(post(mine.admin() + "/credentials/reveal"), mine.owner(), null).andExpect(status().isNotFound());
		Account admin = new Account("", email, login(email, chosen));
		assertThat(data(send(get(mine.admin()), admin, null)).at("/role").asText()).isEqualTo("OWNER");

		// no admin block: the platform account is the login
		Shop plain = shop();
		await(plain, "done");
		JsonNode success = data(send(get(plain.admin() + "/success"), plain.owner(), null));
		assertThat(success.at("/credentials/available").asBoolean()).isFalse();
		assertThat(success.at("/credentials/email").asText()).isEqualTo(plain.owner().email());
		send(post(plain.admin() + "/credentials/reveal"), plain.owner(), null).andExpect(status().isNotFound());
	}

	@Test
	void accessMailGoesToTheOwnerNeverCarriesAPasswordAndIsRateLimited() throws Exception {
		Shop shop = shop();
		await(shop, "done");
		JsonNode sent = data(send(post(shop.admin() + "/credentials/email"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(sent.at("/sentTo/0").asText()).isEqualTo(shop.owner().email());
		assertThat(mail.latest(shop.owner().email(), "store-access")).isPresent();
		assertThat(mail.latest(shop.owner().email(), "store-access").get().link()).endsWith("/admin");
		send(post(shop.admin() + "/credentials/email"), shop.owner(), null).andExpect(status().isOk());
		send(post(shop.admin() + "/credentials/email"), shop.owner(), null).andExpect(status().isOk());
		send(post(shop.admin() + "/credentials/email"), shop.owner(), null).andExpect(status().isTooManyRequests());
	}

	@Test
	void qrCodeIsPublicForALiveStoreOnly() throws Exception {
		Shop shop = shop();
		mockMvc.perform(get(shop.admin() + "/qr")).andExpect(status().isNotFound());
		await(shop, "done");
		MvcResult svg = mockMvc.perform(get(shop.admin() + "/qr")).andExpect(status().isOk()).andReturn();
		assertThat(svg.getResponse().getContentType()).startsWith("image/svg+xml");
		assertThat(svg.getResponse().getContentAsString()).startsWith("<svg").contains("viewBox");
		byte[] png = mockMvc.perform(get(shop.admin() + "/qr").param("format", "png").param("size", "300"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
		assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
		mockMvc.perform(get("/api/v1/stores/" + "0".repeat(24) + "/qr")).andExpect(status().isNotFound());
		JsonNode share = data(send(get(shop.admin() + "/share-link"), shop.owner(), null).andExpect(status().isOk()));
		assertThat(share.at("/url").asText()).isEqualTo("https://" + shop.domain());
		assertThat(share.at("/ogImage").asText()).contains("/qr?format=png");
	}

	// ------------------------------------------------------------------ export (I-05 … I-09)

	private Map<String, byte[]> unzip(byte[] bytes) throws Exception {
		Map<String, byte[]> files = new LinkedHashMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
			ZipEntry entry = zip.getNextEntry();
			while (entry != null) {
				files.put(entry.getName(), zip.readAllBytes());
				entry = zip.getNextEntry();
			}
		}
		return files;
	}

	private JsonNode awaitExport(Shop shop, Account who, String exportId) throws Exception {
		long deadline = System.currentTimeMillis() + 30_000;
		JsonNode view = null;
		while (System.currentTimeMillis() < deadline) {
			view = data(send(get(shop.admin() + "/export/" + exportId), who, null).andExpect(status().isOk()));
			if (!"queued".equals(view.at("/state").asText()) && !"running".equals(view.at("/state").asText())) {
				return view;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("Export never finished: " + view);
	}

	@Test
	void exportBuildsAZipWithTheExpectedFilesAndNoSecretAnywhere() throws Exception {
		String adminEmail = "export-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
		Shop shop = shop(adminInput(adminEmail, "generate", null), false, "bought-elsewhere");
		await(shop, "done");
		// even a temporary password that was already revealed must not show up in the archive
		String password = data(send(post(shop.admin() + "/credentials/reveal"), shop.owner(), null))
				.at("/temporaryPassword").asText();

		JsonNode started = data(send(post(shop.admin() + "/export"), shop.owner(), mapper.createObjectNode()
				.put("includeAdmin", true).put("includeCredentials", true).put("includeOrders", true))
				.andExpect(status().isAccepted()));
		String exportId = started.at("/exportId").asText();
		assertThat(started.at("/jobId").asText()).isNotBlank();
		JsonNode job = awaitJob(shop.owner(), started.at("/jobId").asText());
		assertThat(job.at("/state").asText()).isEqualTo("done");
		assertThat(job.at("/type").asText()).isEqualTo("export");

		JsonNode view = awaitExport(shop, shop.owner(), exportId);
		assertThat(view.at("/state").asText()).isEqualTo("done");
		assertThat(view.at("/standalone").asBoolean()).isTrue();
		assertThat(view.at("/bytes").asLong()).isGreaterThan(100_000);
		assertThat(view.at("/fileName").asText()).isEqualTo(shop.domain() + "-site.zip");
		assertThat(Instant.parse(view.at("/expiresAt").asText())).isAfter(Instant.now());
		List<String> listed = new ArrayList<>();
		view.at("/files").forEach(f -> listed.add(f.asText()));
		assertThat(listed).contains("index.html", "store.config.json", "CNAME", "_redirects", "vercel.json",
				"robots.txt", "sitemap.xml", "DNS-SETUP.md", "README.md", "ADMIN-CREDENTIALS.txt");
		assertThat(listed.stream().anyMatch(f -> f.startsWith("assets/"))).isTrue();

		MvcResult download = send(get(view.at("/downloadUrl").asText()), shop.owner(), null)
				.andExpect(status().isOk()).andReturn();
		assertThat(download.getResponse().getContentType()).isEqualTo("application/zip");
		assertThat(download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION))
				.contains("attachment").contains(shop.domain() + "-site.zip");
		Map<String, byte[]> files = unzip(download.getResponse().getContentAsByteArray());
		assertThat(files.keySet()).containsAll(listed);
		assertThat(new String(files.get("CNAME"), StandardCharsets.UTF_8).trim()).isEqualTo(shop.domain());
		assertThat(new String(files.get("_redirects"), StandardCharsets.UTF_8)).contains("www." + shop.domain());
		assertThat(new String(files.get("DNS-SETUP.md"), StandardCharsets.UTF_8)).contains("| A | @ |")
				.contains("| A | www |");
		assertThat(new String(files.get("sitemap.xml"), StandardCharsets.UTF_8)).contains("https://" + shop.domain());
		assertThat(new String(files.get("index.html"), StandardCharsets.UTF_8)).contains("id=\"root\"");

		// the config is the sanitised store in the frontend's shape
		JsonNode config = mapper.readTree(files.get("store.config.json"));
		assertThat(config.at("/id").asText()).isEqualTo(shop.id());
		assertThat(config.at("/domain/name").asText()).isEqualTo(shop.domain());
		assertThat(config.at("/catalog/products").size()).isEqualTo(8);
		assertThat(config.at("/catalog/categories").size()).isGreaterThan(2);
		assertThat(config.at("/catalog/products/0/images/0/colors").size()).isEqualTo(3);
		assertThat(config.at("/design/palette/primary").asText()).startsWith("#");
		assertThat(config.at("/admin/passwordHash").asText()).isEmpty();
		assertThat(config.at("/admin/initialPasswordPlain").asText()).isEmpty();
		assertThat(config.at("/settings/team").size()).isZero();
		assertThat(config.at("/orders").isArray()).isTrue();

		// grep the whole archive for anything that looks like a secret
		for (Map.Entry<String, byte[]> file : files.entrySet()) {
			String text = new String(file.getValue(), StandardCharsets.ISO_8859_1);
			assertThat(text).as(file.getKey()).doesNotContain("$2a$").doesNotContain("$2b$")
					.doesNotContain("passwordCipher").doesNotContain("passwordHash\":\"$")
					.doesNotContain(password);
		}
		assertThat(new String(files.get("ADMIN-CREDENTIALS.txt"), StandardCharsets.UTF_8)).contains(adminEmail)
				.contains("not stored");

		// I-05 gives the same sanitised config; I-09 the DNS guide alone
		JsonNode apiConfig = json(send(get(shop.admin() + "/export/config"), shop.owner(), null)
				.andExpect(status().isOk()).andReturn());
		assertThat(apiConfig.at("/admin/passwordHash").asText()).isEmpty();
		assertThat(apiConfig.at("/catalog/products").size()).isEqualTo(8);
		assertThat(apiConfig.toString()).doesNotContain("$2a$").doesNotContain(password);
		MvcResult dnsMd = send(get(shop.admin() + "/export/files/dns-setup"), shop.owner(), null)
				.andExpect(status().isOk()).andReturn();
		assertThat(dnsMd.getResponse().getContentAsString(StandardCharsets.UTF_8))
				.isEqualTo(new String(files.get("DNS-SETUP.md"), StandardCharsets.UTF_8));
	}

	@Test
	void exportWithoutAdminOrCredentialsLeavesThoseFilesOut() throws Exception {
		Shop shop = shop();
		await(shop, "done");
		JsonNode started = data(send(post(shop.admin() + "/export"), shop.owner(), mapper.createObjectNode()
				.put("includeAdmin", false).put("includeCredentials", false)).andExpect(status().isAccepted()));
		JsonNode view = awaitExport(shop, shop.owner(), started.at("/exportId").asText());
		List<String> files = new ArrayList<>();
		view.at("/files").forEach(f -> files.add(f.asText()));
		assertThat(files).doesNotContain("ADMIN-CREDENTIALS.txt");
		assertThat(files.stream().filter(f -> f.startsWith("assets/AdminApp-"))).isEmpty();
		assertThat(files).contains("index.html");
	}

	@Test
	void theDownloadLinkIsSignedExpiresAndIsMemberOnly() throws Exception {
		Shop shop = shop();
		await(shop, "done");
		String exportId = data(send(post(shop.admin() + "/export"), shop.owner(), mapper.createObjectNode()
				.put("includeAdmin", false)).andExpect(status().isAccepted())).at("/exportId").asText();
		JsonNode view = awaitExport(shop, shop.owner(), exportId);
		String url = view.at("/downloadUrl").asText();
		String token = url.substring(url.indexOf("token=") + 6);
		String base = shop.admin() + "/export/" + exportId + "/download";
		String plain = java.net.URLDecoder.decode(token, StandardCharsets.UTF_8);

		send(get(url), shop.owner(), null).andExpect(status().isOk());
		// no token, a forged token, a tampered signature, a token of another export: all refused
		send(get(base), shop.owner(), null).andExpect(status().isForbidden());
		send(get(base).param("token", "garbage"), shop.owner(), null).andExpect(status().isForbidden());
		send(get(base).param("token", plain.substring(0, plain.length() - 2) + "xx"), shop.owner(), null)
				.andExpect(status().isForbidden());
		String other = data(send(post(shop.admin() + "/export"), shop.owner(), mapper.createObjectNode()
				.put("includeAdmin", false))).at("/exportId").asText();
		JsonNode otherView = awaitExport(shop, shop.owner(), other);
		String otherUrl = otherView.at("/downloadUrl").asText();
		String otherToken = java.net.URLDecoder.decode(otherUrl.substring(otherUrl.indexOf("token=") + 6),
				StandardCharsets.UTF_8);
		send(get(base).param("token", otherToken), shop.owner(), null).andExpect(status().isForbidden());
		// a valid link is useless without the member's own bearer token, or for a stranger
		mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
		send(get(url), registerAndLogin(), null).andExpect(status().isNotFound());

		// once the export has expired the same link answers 410 and the status says so
		mongo.updateFirst(Query.query(Criteria.where("_id").is(exportId)),
				new Update().set("expiresAt", Instant.now().minusSeconds(5)), "exports");
		send(get(url), shop.owner(), null).andExpect(status().isGone());
		JsonNode expired = awaitExport(shop, shop.owner(), exportId);
		assertThat(expired.at("/state").asText()).isEqualTo("expired");
		assertThat(expired.has("downloadUrl")).isFalse();
		send(get(shop.admin() + "/export/" + "0".repeat(24)), shop.owner(), null).andExpect(status().isNotFound());
	}

	@Test
	void exportRolesAndTheProvisioningGuard() throws Exception {
		Shop shop = shop();
		// not while the store is still being built
		if ("provisioning".equals(store(shop).at("/status").asText())) {
			send(post(shop.admin() + "/export"), shop.owner(), null).andExpect(status().isConflict());
		}
		await(shop, "done");
		Account manager = member(shop, StoreRole.MANAGER);
		Account support = member(shop, StoreRole.SUPPORT);
		send(post(shop.admin() + "/export"), manager, null).andExpect(status().isAccepted());
		send(post(shop.admin() + "/export"), support, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/export/config"), manager, null).andExpect(status().isOk());
		send(get(shop.admin() + "/export/config"), support, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/success"), manager, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/share-link"), manager, null).andExpect(status().isOk());
	}

	// ------------------------------------------------------------------ domains (H-02 … H-11)

	@Test
	void availabilityPricesAFreeDomainAndSuggestsAlternativesForATakenOne() throws Exception {
		Shop shop = shop();
		Account anyone = registerAndLogin();
		JsonNode taken = data(send(post("/api/v1/domains/availability"), anyone,
				mapper.createObjectNode().put("domain", shop.domain())).andExpect(status().isOk()));
		assertThat(taken.at("/available").asBoolean()).isFalse();
		assertThat(taken.at("/suggestions").size()).isGreaterThan(0);
		String free = "free" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".com";
		JsonNode ok = data(send(post("/api/v1/domains/availability"), anyone,
				mapper.createObjectNode().put("domain", free)).andExpect(status().isOk()));
		assertThat(ok.at("/available").asBoolean()).isTrue();
		assertThat(ok.at("/price").asDouble()).isGreaterThan(0);
		assertThat(ok.at("/currency").asText()).isEqualTo("USD");
		JsonNode bad = data(send(post("/api/v1/domains/availability"), anyone,
				mapper.createObjectNode().put("domain", "not a domain")).andExpect(status().isOk()));
		assertThat(bad.at("/valid").asBoolean()).isFalse();
		mockMvc.perform(post("/api/v1/domains/availability").contentType(MediaType.APPLICATION_JSON)
				.content("{\"domain\":\"a.com\"}")).andExpect(status().isUnauthorized());
		await(shop, "done");
	}

	@Test
	void sslBeforeDnsIs422DomainTakenIs409AndTheVerifyThenSslFlowWorks() throws Exception {
		Shop shop = shop(null, true, "bought-elsewhere");
		Shop other = shop(null, true, "bought-elsewhere");
		// H-04 / H-06: two A records, nothing else to add
		JsonNode domain = data(send(get(shop.admin() + "/domain"), shop.owner(), null).andExpect(status().isOk()));
		assertThat(domain.at("/dnsStatus").asText()).isEqualTo("pending");
		assertThat(domain.at("/records/0/type").asText()).isEqualTo("A");
		assertThat(domain.at("/records/1/type").asText()).isEqualTo("A");
		assertThat(domain.at("/records/1/host").asText()).isEqualTo("www");
		// no server address in the tests: a placeholder, never somebody else's IP
		assertThat(domain.at("/records/1/value").asText()).isEqualTo(DomainProperties.IP_PLACEHOLDER);
		assertThat(domain.at("/redirects/wwwToApex").asBoolean()).isTrue();
		JsonNode records = data(send(get(shop.admin() + "/domain/records"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(records.size()).isEqualTo(2);

		// SSL before DNS
		MvcResult early = send(post(shop.admin() + "/domain/ssl"), shop.owner(), null)
				.andExpect(status().isUnprocessableEntity()).andReturn();
		assertThat(json(early).at("/code").asText()).isEqualTo("DNS_NOT_VERIFIED");

		// a domain another store uses
		MvcResult taken = send(put(shop.admin() + "/domain"), shop.owner(), mapper.createObjectNode()
				.put("name", other.domain()).put("mode", "bought-elsewhere")).andExpect(status().isConflict())
				.andReturn();
		assertThat(json(taken).at("/code").asText()).isEqualTo("DOMAIN_TAKEN");
		send(put(shop.admin() + "/domain"), shop.owner(), mapper.createObjectNode().put("name", "1.2.3.4"))
				.andExpect(status().isUnprocessableEntity());

		// DNS not there yet: the check ends propagating, not failed
		dns.status.set(DnsVerifier.Status.PROPAGATING);
		try {
			String job = data(send(post(shop.admin() + "/domain/verify"), shop.owner(), null)
					.andExpect(status().isAccepted())).at("/jobId").asText();
			JsonNode first = awaitJob(shop.owner(), job);
			assertThat(first.at("/state").asText()).isEqualTo("done");
			assertThat(first.at("/result/dnsStatus").asText()).isEqualTo("propagating");
			assertThat(data(send(get(shop.admin() + "/domain"), shop.owner(), null)).at("/dnsStatus").asText())
					.isEqualTo("propagating");
			send(post(shop.admin() + "/domain/ssl"), shop.owner(), null).andExpect(status().isUnprocessableEntity());
		} finally {
			dns.status.set(DnsVerifier.Status.VERIFIED);
		}
		String job = data(send(post(shop.admin() + "/domain/verify"), shop.owner(), null)).at("/jobId").asText();
		assertThat(awaitJob(shop.owner(), job).at("/result/dnsStatus").asText()).isEqualTo("verified");
		assertThat(data(send(get(shop.admin() + "/domain"), shop.owner(), null)).at("/verifiedAt").asText())
				.isNotBlank();

		String ssl = data(send(post(shop.admin() + "/domain/ssl"), shop.owner(), null)
				.andExpect(status().isAccepted())).at("/jobId").asText();
		JsonNode issued = awaitJob(shop.owner(), ssl);
		assertThat(issued.at("/state").asText()).isEqualTo("done");
		assertThat(issued.at("/result/sslStatus").asText()).isEqualTo("issued");
		assertThat(data(send(get(shop.admin() + "/domain"), shop.owner(), null)).at("/sslStatus").asText())
				.isEqualTo("issued");
		send(post(shop.admin() + "/domain/ssl"), shop.owner(), null).andExpect(status().isConflict());

		JsonNode health = data(send(get(shop.admin() + "/domain/health"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(health.at("/dns").asText()).isEqualTo("ok");
		assertThat(health.at("/tls/valid").asBoolean()).isTrue();
		assertThat(health.at("/http/status").asInt()).isEqualTo(200);
	}

	@Test
	void changingTheDomainResetsDnsStartsAVerificationAndCanBeDetached() throws Exception {
		Shop shop = shop(null, true, "bought-elsewhere");
		String name = "moved" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".com";
		JsonNode changed = data(send(put(shop.admin() + "/domain"), shop.owner(), mapper.createObjectNode()
				.put("name", name).put("mode", "bought-elsewhere").put("registrar", "Namecheap"))
				.andExpect(status().isOk()));
		assertThat(changed.at("/name").asText()).isEqualTo(name);
		assertThat(changed.at("/registrar").asText()).isEqualTo("Namecheap");
		String jobId = changed.at("/jobId").asText();
		assertThat(jobId).isNotBlank();
		JsonNode job = awaitJob(shop.owner(), jobId);
		assertThat(job.at("/type").asText()).isEqualTo("dns-verify");
		// the fake resolver verifies it straight away; SSL was reset by the change
		JsonNode domain = data(send(get(shop.admin() + "/domain"), shop.owner(), null));
		assertThat(domain.at("/dnsStatus").asText()).isEqualTo("verified");
		assertThat(domain.at("/sslStatus").asText()).isEqualTo("pending");
		assertThat(store(shop).at("/domain/name").asText()).isEqualTo(name);
		// the old name is free again for somebody else
		assertThat(data(send(post("/api/v1/domains/availability"), shop.owner(),
				mapper.createObjectNode().put("domain", shop.domain()))).at("/available").asBoolean()).isTrue();

		// H-10 redirects
		JsonNode redirects = data(send(patch(shop.admin() + "/domain/redirects"), shop.owner(),
				mapper.createObjectNode().put("wwwToApex", false)).andExpect(status().isOk()));
		assertThat(redirects.at("/wwwToApex").asBoolean()).isFalse();
		assertThat(redirects.at("/httpToHttps").asBoolean()).isTrue();
		send(patch(shop.admin() + "/domain/redirects"), shop.owner(), mapper.createObjectNode())
				.andExpect(status().isUnprocessableEntity());

		// H-09 detach: back to a platform address
		JsonNode detached = data(send(delete(shop.admin() + "/domain"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(detached.at("/name").asText()).endsWith(".storefront-studio.app");
		assertThat(detached.at("/mode").asText()).isEqualTo("platform-subdomain");
		assertThat(detached.at("/dnsStatus").asText()).isEqualTo("verified");
	}

	@Test
	void purchaseIsSimulatedInDemoModeRefusedElsewhereAndOnlyForPlatformDomains() throws Exception {
		Shop own = shop(null, true, "bought-elsewhere");
		send(post(own.admin() + "/domain/purchase"), own.owner(), mapper.createObjectNode().put("confirm", true))
				.andExpect(status().isUnprocessableEntity());

		Shop buy = shop(null, true, "bought-through-platform");
		send(post(buy.admin() + "/domain/purchase"), buy.owner(), mapper.createObjectNode().put("confirm", false))
				.andExpect(status().isUnprocessableEntity());
		JsonNode purchase = data(send(post(buy.admin() + "/domain/purchase"), buy.owner(),
				mapper.createObjectNode().put("confirm", true)).andExpect(status().isOk()));
		assertThat(purchase.at("/orderId").asText()).startsWith("DEMO-");
		assertThat(purchase.at("/simulated").asBoolean()).isTrue();
		assertThat(purchase.at("/status").asText()).isEqualTo("paid");
		assertThat(purchase.at("/amount").asDouble()).isGreaterThan(0);
		assertThat(data(send(get(buy.admin() + "/domain"), buy.owner(), null)).at("/purchased").asBoolean())
				.isTrue();
		send(post(buy.admin() + "/domain/purchase"), buy.owner(), mapper.createObjectNode().put("confirm", true))
				.andExpect(status().isConflict());

		Shop prod = shop(null, true, "bought-through-platform");
		String env = app.getEnv();
		boolean demo = app.isDemoMode();
		app.setEnv("prod");
		app.setDemoMode(false);
		try {
			MvcResult noPay = send(post(prod.admin() + "/domain/purchase"), prod.owner(),
					mapper.createObjectNode().put("confirm", true)).andExpect(status().isPaymentRequired())
					.andReturn();
			assertThat(json(noPay).at("/code").asText()).isEqualTo("PAYMENT_REQUIRED");
		} finally {
			app.setEnv(env);
			app.setDemoMode(demo);
		}
	}

	@Test
	void domainRolesAndTenantIsolation() throws Exception {
		Shop shop = shop(null, true, "bought-elsewhere");
		Account manager = member(shop, StoreRole.MANAGER);
		Account support = member(shop, StoreRole.SUPPORT);
		Account stranger = registerAndLogin();
		send(get(shop.admin() + "/domain"), support, null).andExpect(status().isOk());
		send(get(shop.admin() + "/domain/records"), support, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/domain/records"), manager, null).andExpect(status().isOk());
		send(get(shop.admin() + "/domain/health"), manager, null).andExpect(status().isOk());
		send(get(shop.admin() + "/domain/health"), support, null).andExpect(status().isForbidden());
		send(put(shop.admin() + "/domain"), manager, mapper.createObjectNode().put("name", "x-" + shop.domain()))
				.andExpect(status().isForbidden());
		send(post(shop.admin() + "/domain/verify"), manager, null).andExpect(status().isForbidden());
		send(post(shop.admin() + "/domain/ssl"), manager, null).andExpect(status().isForbidden());
		send(delete(shop.admin() + "/domain"), manager, null).andExpect(status().isForbidden());
		send(patch(shop.admin() + "/domain/redirects"), manager, mapper.createObjectNode().put("wwwToApex", true))
				.andExpect(status().isForbidden());
		send(post(shop.admin() + "/domain/purchase"), manager, null).andExpect(status().isForbidden());
		for (MockHttpServletRequestBuilder request : List.of(get(shop.admin() + "/domain"),
				get(shop.admin() + "/domain/records"), post(shop.admin() + "/domain/verify"),
				get(shop.admin() + "/domain/health"), get(shop.admin() + "/success"),
				post(shop.admin() + "/export"))) {
			send(request, stranger, null).andExpect(status().isNotFound());
		}
		mockMvc.perform(get(shop.admin() + "/domain")).andExpect(status().isUnauthorized());
		assertThat(new DemoDnsVerifier().check("a.com", null).status()).isEqualTo(DnsVerifier.Status.VERIFIED);
	}

	@Test
	void changingTheDomainWhileProvisioningIsRefused() throws Exception {
		dns.status.set(DnsVerifier.Status.PENDING);
		try {
			Shop shop = shop();
			await(shop, "waiting");
			send(put(shop.admin() + "/domain"), shop.owner(), mapper.createObjectNode().put("name",
					"later" + UUID.randomUUID().toString().substring(0, 8) + ".com")).andExpect(status().isConflict());
			send(delete(shop.admin() + "/domain"), shop.owner(), null).andExpect(status().isConflict());
			send(post(shop.admin() + "/provisioning/cancel"), shop.owner(), null).andExpect(status().isOk());
		} finally {
			dns.status.set(DnsVerifier.Status.VERIFIED);
		}
	}

	private void gate(String domain, int expected) throws Exception {
		mockMvc.perform(get("/api/v1/public/domains/allowed").param("domain", domain))
				.andExpect(status().is(expected));
	}

	@Test
	void certificatesAreOnlyAllowedForDomainsOfAStore() throws Exception {
		Shop shop = shop(null, true, "bought-elsewhere");
		gate(shop.domain(), 200);
		gate("WWW." + shop.domain(), 200);
		gate("x." + shop.domain(), 404);
		gate("nobody" + shop.domain(), 404);
		send(delete(shop.admin() + "/domain"), shop.owner(), null).andExpect(status().isOk());
		gate(shop.domain(), 404);
		gate(storeRepository.findById(shop.id()).orElseThrow().getDomain().getName(), 404);
	}

	@Test
	void withAServerAddressTheStoreOpensAtOnceAndTheDomainConnectsByItself() throws Exception {
		domainProps.setServerIp("203.0.113.10");
		dns.status.set(DnsVerifier.Status.PENDING);
		try {
			Shop shop = shop();
			await(shop, "done");
			assertThat(store(shop).at("/status").asText()).isEqualTo("live");
			JsonNode before = data(send(get(shop.admin() + "/domain"), shop.owner(), null));
			assertThat(before.at("/live").asBoolean()).isFalse();
			assertThat(before.at("/sslStatus").asText()).isEqualTo("pending");
			assertThat(before.at("/records/0/value").asText()).isEqualTo("203.0.113.10");
			assertThat(links.page(storeRepository.findById(shop.id()).orElseThrow(), "order/1"))
					.endsWith("/site/" + shop.id() + "/order/1");

			dns.status.set(DnsVerifier.Status.VERIFIED);
			for (int i = 0; i < 20 && !storeRepository.findById(shop.id()).orElseThrow().getDomain()
					.isServedLive(); i++) {
				connector.sweep();
			}
			JsonNode after = data(send(get(shop.admin() + "/domain"), shop.owner(), null));
			assertThat(after.at("/live").asBoolean()).isTrue();
			assertThat(after.at("/dnsStatus").asText()).isEqualTo("verified");
			assertThat(after.at("/sslStatus").asText()).isEqualTo("issued");
			assertThat(links.page(storeRepository.findById(shop.id()).orElseThrow(), "order/1"))
					.isEqualTo("https://" + shop.domain() + "/order/1");

			// a check without news leaves the version alone, so an open admin form does not go stale
			Long version = storeRepository.findById(shop.id()).orElseThrow().getVersion();
			Instant checked = storeRepository.findById(shop.id()).orElseThrow().getDomain().getCheckedAt();
			connector.check(storeRepository.findById(shop.id()).orElseThrow());
			assertThat(storeRepository.findById(shop.id()).orElseThrow().getVersion()).isEqualTo(version);
			assertThat(storeRepository.findById(shop.id()).orElseThrow().getDomain().getCheckedAt()).isAfter(checked);
		} finally {
			dns.status.set(DnsVerifier.Status.VERIFIED);
			domainProps.setServerIp("");
		}
	}
}
