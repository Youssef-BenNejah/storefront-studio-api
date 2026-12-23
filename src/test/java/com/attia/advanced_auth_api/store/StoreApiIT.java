package com.attia.advanced_auth_api.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.design.SurpriseEngine;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Phase 1 contract: reference data, drafts, design engine, domain validation, stores and tenant isolation. */
@TestPropertySource(properties = "app.demo-mode=true")
class StoreApiIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;
	@Autowired
	private SurpriseEngine surprise;
	@Autowired
	private StoreMemberRepository memberRepository;
	@Autowired
	private StoreRepository storeRepository;

	private static String unique(String prefix) {
		return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
	}

	private ObjectNode storeBody(String name, String domain) {
		ObjectNode body = mapper.createObjectNode();
		ObjectNode identity = body.putObject("identity");
		identity.put("name", name);
		identity.put("slogan", "Rare botanicals, composed in small batches");
		identity.put("description", "An independent perfume studio.");
		identity.put("logoMode", "generated-monogram");
		identity.put("businessType", "perfume-beauty");
		identity.put("language", "en");
		identity.put("currency", "USD");
		identity.put("country", "France");
		identity.put("email", "Hello@Example.com");
		identity.put("phone", "+33 1 84 80 20 20");
		identity.putObject("socials").put("instagram", "@maison");
		ObjectNode domainNode = body.putObject("domain");
		domainNode.put("name", domain);
		domainNode.put("mode", "bought-elsewhere");
		domainNode.put("registrar", "Cloudflare");
		DesignConfig design = presets.createDefaultDesign("perfume-beauty", "en", 4121);
		body.set("design", mapper.valueToTree(design));
		body.put("productCount", 16);
		return body;
	}

	private ResultActions create(Account account, ObjectNode body, String key) throws Exception {
		return mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant").header(HttpHeaders.AUTHORIZATION, bearer(account))
				.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body)));
	}

	private String createStore(Account account, String name) throws Exception {
		MvcResult result = create(account, storeBody(name, unique("shop") + ".com"), UUID.randomUUID().toString())
				.andExpect(status().isAccepted()).andReturn();
		return json(result).at("/data/store/id").asText();
	}

	// ------------------------------------------------------------------ custom type and payment methods

	@Test
	void aCustomBusinessTypeIsKeptAndCopied() throws Exception {
		Account owner = registerAndLogin();
		ObjectNode body = storeBody("Olive House", unique("olive") + ".com");
		((ObjectNode) body.get("identity")).put("businessTypeLabel", "  Olive oil  ").put("currency", "TND");
		String id = json(create(owner, body, UUID.randomUUID().toString()).andExpect(status().isAccepted())
				.andReturn()).at("/data/store/id").asText();
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.identity.businessType").value("perfume-beauty"))
				.andExpect(jsonPath("$.data.identity.businessTypeLabel").value("Olive oil"))
				.andExpect(jsonPath("$.data.identity.currency").value("TND"));

		ObjectNode tooLong = storeBody("Long", unique("long") + ".com");
		((ObjectNode) tooLong.get("identity")).put("businessTypeLabel", "x".repeat(41));
		create(owner, tooLong, UUID.randomUUID().toString()).andExpect(status().isBadRequest());
	}

	@Test
	void onlyCashOnDeliveryIsAcceptedEvenForStoresSavedWithCard() throws Exception {
		Account owner = registerAndLogin();
		ObjectNode card = storeBody("Card Shop", unique("card") + ".com");
		card.putObject("settings").putArray("paymentMethods").add("Card");
		create(owner, card, UUID.randomUUID().toString()).andExpect(status().isBadRequest());

		String id = createStore(owner, "Old Shop");
		StoreDocument old = storeRepository.findById(id).orElseThrow();
		assertThat(old.getSettings().getPaymentMethods()).containsExactly("Cash on delivery");
		old.getSettings().setPaymentMethods(new java.util.ArrayList<>(java.util.List.of("Card")));
		storeRepository.save(old);
		mockMvc.perform(get("/api/v1/public/stores/" + id + "/checkout/config")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.paymentMethods.length()").value(1))
				.andExpect(jsonPath("$.data.paymentMethods[0]").value("Cash on delivery"));
	}

	// ------------------------------------------------------------------ reference data

	@Test
	void referenceDataIsPublicCacheableAndMatchesTheFrontendConstants() throws Exception {
		assertThat(count("/api/v1/reference/palettes")).isEqualTo(14);
		assertThat(count("/api/v1/reference/font-pairs")).isEqualTo(16);
		assertThat(count("/api/v1/reference/business-types")).isEqualTo(10);
		assertThat(count("/api/v1/reference/style-presets")).isEqualTo(8);
		assertThat(count("/api/v1/reference/sections")).isEqualTo(13);
		assertThat(count("/api/v1/reference/currencies")).isEqualTo(7);
		assertThat(count("/api/v1/reference/countries")).isEqualTo(18);
		assertThat(count("/api/v1/reference/registrars")).isEqualTo(7);
		assertThat(count("/api/v1/reference/blocked-domains")).isEqualTo(8);
		assertThat(count("/api/v1/reference/payment-methods")).isGreaterThanOrEqualTo(6);
		assertThat(count("/api/v1/reference/static-pages")).isEqualTo(7);
		mockMvc.perform(get("/api/v1/reference/design-options")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.headers.length()").value(5))
				.andExpect(jsonPath("$.data.productCardVariants.length()").value(8));
		MvcResult first = mockMvc.perform(get("/api/v1/reference/palettes")).andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("max-age=3600")))
				.andExpect(header().exists(HttpHeaders.ETAG)).andReturn();
		String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
		mockMvc.perform(get("/api/v1/reference/palettes").header(HttpHeaders.IF_NONE_MATCH, etag))
				.andExpect(status().isNotModified());
	}

	@Test
	void catalogSeedReturnsRealProductsForABusinessType() throws Exception {
		mockMvc.perform(get("/api/v1/reference/catalog-seed?type=fashion&language=fr&count=24"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.products.length()").value(24))
				.andExpect(jsonPath("$.data.categories.length()").value(6))
				.andExpect(jsonPath("$.data.products[0].images[0].url").isNotEmpty());
		mockMvc.perform(get("/api/v1/reference/catalog-seed?type=fashion&count=5")).andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/v1/reference/catalog-seed?type=nope&count=8")).andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/v1/reference/catalog-seed?type=general&count=0")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.products.length()").value(0));
	}

	private int count(String path) throws Exception {
		MvcResult result = mockMvc.perform(get(path)).andExpect(status().isOk()).andReturn();
		return json(result).at("/data").size();
	}

	// ------------------------------------------------------------------ design engine and domains

	@Test
	void surpriseIsDeterministicAndScoresAreStable() throws Exception {
		Account user = registerAndLogin();
		DesignConfig design = presets.createDefaultDesign("fashion", "en", 48213);
		Map<String, Object> request = Map.of("design", design, "seed", 4242, "scope", "all");
		String a = surpriseCall(user, request);
		String b = surpriseCall(user, request);
		String c = surpriseCall(user, Map.of("design", design, "seed", 4243, "scope", "all"));
		assertThat(b).isEqualTo(a);
		assertThat(c).isNotEqualTo(a);
		DesignConfig expected = surprise.surprise(design, 4242, "all", List.of(), false);
		assertThat(json(mockMvc.perform(post("/api/v1/design/surprise").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
				.andReturn()).at("/data/design/palette/primary").asText()).isEqualTo(expected.getPalette().getPrimary());
		mockMvc.perform(post("/api/v1/design/surprise").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("design", design, "scope", "bogus"))))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mockMvc.perform(post("/api/v1/design/surprise").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(request))).andExpect(status().isUnauthorized());
	}

	private String surpriseCall(Account user, Map<String, Object> request) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/design/surprise")
				.header(HttpHeaders.AUTHORIZATION, bearer(user)).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(request))).andExpect(status().isOk()).andReturn();
		return json(result).at("/data").toString();
	}

	@Test
	void uniquenessIsAuthoritativeAgainstTheCallersOwnStores() throws Exception {
		Account user = registerAndLogin();
		DesignConfig design = presets.createDefaultDesign("perfume-beauty", "en", 4121);
		Map<String, Object> request = Map.of("design", design);
		mockMvc.perform(post("/api/v1/design/uniqueness").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.score").value(100));
		createStore(user, "Twin One");
		MvcResult same = mockMvc.perform(post("/api/v1/design/uniqueness")
				.header(HttpHeaders.AUTHORIZATION, bearer(user)).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(request))).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.score").value(0))
				.andExpect(jsonPath("$.data.mostSimilar.name").value("Twin One"))
				.andExpect(jsonPath("$.data.warnings.length()").value(1)).andReturn();
		assertThat(json(same).at("/data/breakdown").size()).isGreaterThan(10);
		DesignConfig other = surprise.surprise(design, 777, "all", List.of(), false);
		MvcResult different = mockMvc.perform(post("/api/v1/design/uniqueness")
				.header(HttpHeaders.AUTHORIZATION, bearer(user)).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("design", other)))).andExpect(status().isOk()).andReturn();
		int score = json(different).at("/data/score").asInt();
		assertThat(score).isBetween(1, 100);
		MvcResult again = mockMvc.perform(post("/api/v1/design/uniqueness")
				.header(HttpHeaders.AUTHORIZATION, bearer(user)).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("design", other)))).andReturn();
		assertThat(json(again).at("/data/score").asInt()).isEqualTo(score);
	}

	@Test
	void contrastReportListsRatiosAndAaResults() throws Exception {
		Account user = registerAndLogin();
		DesignConfig design = presets.createDefaultDesign("perfume-beauty", "en", 4121);
		mockMvc.perform(post("/api/v1/design/contrast").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("palette", design.getPalette()))))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.pairs[0].foreground").value("text"))
				.andExpect(jsonPath("$.data.pairs[0].ratio").isNumber())
				.andExpect(jsonPath("$.data.allAaPass").value(true));
		design.getPalette().setText("#eeeeee");
		design.getPalette().setBackground("#ffffff");
		mockMvc.perform(post("/api/v1/design/contrast").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("palette", design.getPalette()))))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.pairs[0].aa").value(false))
				.andExpect(jsonPath("$.data.allAaPass").value(false));
	}

	@Test
	void domainValidationMirrorsTheFrontendRules() throws Exception {
		Account user = registerAndLogin();
		assertThat(validate(user, "https://RoseParfum.com/").at("/data/domain").asText()).isEqualTo("roseparfum.com");
		assertThat(validate(user, "roseparfum.tn").at("/data/message").asText()).contains("Tunisian");
		assertThat(validate(user, "my-shop.myshopify.com").at("/data/code").asText()).isEqualTo("DOMAIN_BLOCKED");
		assertThat(validate(user, "192.168.1.1").at("/data/code").asText()).isEqualTo("DOMAIN_INVALID");
		assertThat(validate(user, "not a domain").at("/data/valid").asBoolean()).isFalse();
		assertThat(validate(user, "").at("/data/valid").asBoolean()).isFalse();
		String domain = unique("taken") + ".com";
		create(user, storeBody("Taken Domain Shop", domain), UUID.randomUUID().toString())
				.andExpect(status().isAccepted());
		JsonNode taken = validate(user, domain);
		assertThat(taken.at("/data/valid").asBoolean()).isTrue();
		assertThat(taken.at("/data/available").asBoolean()).isFalse();
	}

	private JsonNode validate(Account user, String domain) throws Exception {
		return json(mockMvc.perform(post("/api/v1/domains/validate").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("domain", domain)))).andExpect(status().isOk())
				.andReturn());
	}

	// ------------------------------------------------------------------ drafts

	@Test
	void draftsAreSavedPerUserWithoutPasswords() throws Exception {
		Account user = registerAndLogin();
		mockMvc.perform(get("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user)))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		ObjectNode draft = storeBody("Draft Shop", "draft-shop.com");
		draft.putObject("admin").put("email", "owner@draft-shop.com").put("fullName", "Owner")
				.put("password", "Secret-Password-1!");
		draft.put("step", 4);
		mockMvc.perform(put("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(draft)))
				.andExpect(status().isNoContent());
		MvcResult saved = mockMvc.perform(get("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION,
				bearer(user))).andExpect(status().isOk()).andExpect(jsonPath("$.data.step").value(4))
				.andExpect(jsonPath("$.data.identity.name").value("Draft Shop"))
				.andExpect(jsonPath("$.data.admin.email").value("owner@draft-shop.com"))
				.andReturn();
		assertThat(saved.getResponse().getContentAsString()).doesNotContain("Secret-Password-1!");
		Account other = registerAndLogin();
		mockMvc.perform(get("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(other)))
				.andExpect(status().isNotFound());
		ObjectNode unknown = mapper.createObjectNode();
		unknown.put("evil", true);
		mockMvc.perform(put("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(unknown)))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		ObjectNode badKey = mapper.createObjectNode();
		badKey.putObject("identity").put("$where", "1");
		mockMvc.perform(put("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(badKey)))
				.andExpect(status().isBadRequest());
		mockMvc.perform(delete("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user)))
				.andExpect(status().isNoContent());
		mockMvc.perform(get("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(user)))
				.andExpect(status().isNotFound());
	}

	// ------------------------------------------------------------------ F-01 create

	@Test
	void createStoreSeedsTheCatalogAndTheOwnerMembership() throws Exception {
		Account owner = registerAndLogin();
		ObjectNode body = storeBody("Maison Néroli " + unique(""), unique("neroli") + ".com");
		MvcResult created = create(owner, body, UUID.randomUUID().toString()).andExpect(status().isAccepted())
				.andExpect(jsonPath("$.data.store.status").value("live"))
				.andExpect(jsonPath("$.data.store.slug").value(org.hamcrest.Matchers.startsWith("maison-neroli-")))
				.andReturn();
		String id = json(created).at("/data/store/id").asText();
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.ETAG))
				.andExpect(jsonPath("$.data.role").value("OWNER"))
				.andExpect(jsonPath("$.data.counts.products").value(16))
				.andExpect(jsonPath("$.data.identity.email").value("hello@example.com"))
				.andExpect(jsonPath("$.data.identity.logoDataUrl").value(org.hamcrest.Matchers.startsWith("data:image/svg+xml,")))
				.andExpect(jsonPath("$.data.design.seed").value(4121))
				.andExpect(jsonPath("$.data.publishedDesignVersion").value(1))
				.andExpect(jsonPath("$.data.settings.paymentMethods.length()").value(1))
				.andExpect(jsonPath("$.data.uniquenessScore").value(100));
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
				.andExpect(jsonPath("$.data.items[0].id").value(id))
				.andExpect(jsonPath("$.data.items[0].design.palette.primary").isNotEmpty())
				.andExpect(jsonPath("$.data.items[0].counts.products").value(16));
		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.stores[0].storeId").value(id))
				.andExpect(jsonPath("$.data.stores[0].role").value("OWNER"));
		mockMvc.perform(get("/api/v1/stores/" + id + "/summary").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.counts.products").value(16))
				.andExpect(jsonPath("$.data.health").value("ok"));
	}

	@Test
	void createStoreValidatesTheBody() throws Exception {
		Account user = registerAndLogin();
		ObjectNode longSlogan = storeBody("Slogan Shop", unique("slogan") + ".com");
		((ObjectNode) longSlogan.get("identity")).put("slogan", "x".repeat(81));
		create(user, longSlogan, UUID.randomUUID().toString()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("identity.slogan"));
		ObjectNode shortName = storeBody("A", unique("short") + ".com");
		create(user, shortName, UUID.randomUUID().toString()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("identity.name"));
		ObjectNode badDomain = storeBody("Bad Domain", "not_a_domain");
		create(user, badDomain, UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("DOMAIN_INVALID"));
		ObjectNode blocked = storeBody("Blocked Domain", "myshop.myshopify.com");
		create(user, blocked, UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("DOMAIN_BLOCKED"));
		ObjectNode badType = storeBody("Bad Type", unique("type") + ".com");
		((ObjectNode) badType.get("identity")).put("businessType", "spaceships");
		create(user, badType, UUID.randomUUID().toString()).andExpect(status().isBadRequest());
		ObjectNode badCount = storeBody("Bad Count", unique("count") + ".com");
		badCount.put("productCount", 7);
		create(user, badCount, UUID.randomUUID().toString()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("productCount"));
		ObjectNode lowContrast = storeBody("Low Contrast", unique("contrast") + ".com");
		((ObjectNode) lowContrast.at("/design/palette")).put("text", "#f0f0f0").put("background", "#ffffff");
		create(user, lowContrast, UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("CONTRAST_FAILED"));
		ObjectNode badDesign = storeBody("Bad Design", unique("design") + ".com");
		((ObjectNode) badDesign.get("design")).put("stylePreset", "gothic");
		create(user, badDesign, UUID.randomUUID().toString()).andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant").header(HttpHeaders.AUTHORIZATION, bearer(user))
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(storeBody("No Key", unique("nokey") + ".com"))))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		mockMvc.perform(post("/api/v1/stores").contentType(MediaType.APPLICATION_JSON)
				.header("Idempotency-Key", "k").content("{}")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(user)))
				.andExpect(jsonPath("$.data.total").value(0));
	}

	@Test
	void duplicateDomainsAreRejectedWithConflict() throws Exception {
		Account first = registerAndLogin();
		Account second = registerAndLogin();
		String domain = unique("dup") + ".com";
		create(first, storeBody("First Owner Shop", domain), UUID.randomUUID().toString())
				.andExpect(status().isAccepted());
		create(second, storeBody("Second Owner Shop", domain.toUpperCase()), UUID.randomUUID().toString())
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOMAIN_TAKEN"));
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(second)))
				.andExpect(jsonPath("$.data.total").value(0));
	}

	@Test
	void idempotencyKeyReplaysTheOriginalStore() throws Exception {
		Account user = registerAndLogin();
		ObjectNode body = storeBody("Replay Shop", unique("replay") + ".com");
		String key = UUID.randomUUID().toString();
		String firstId = json(create(user, body, key).andExpect(status().isAccepted()).andReturn())
				.at("/data/store/id").asText();
		MvcResult replay = create(user, body, key).andExpect(status().isAccepted())
				.andExpect(header().string("Idempotent-Replayed", "true")).andReturn();
		assertThat(json(replay).at("/data/store/id").asText()).isEqualTo(firstId);
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(user)))
				.andExpect(jsonPath("$.data.total").value(1));
		ObjectNode different = storeBody("Replay Shop Changed", unique("replay2") + ".com");
		create(user, different, key).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
	}

	@Test
	void slugsAreUniqueAndSuggestionsAreOffered() throws Exception {
		Account user = registerAndLogin();
		String name = "Slug Twin " + unique("");
		createStore(user, name);
		String second = json(create(user, storeBody(name, unique("slug2") + ".com"), UUID.randomUUID().toString())
				.andExpect(status().isAccepted()).andReturn()).at("/data/store/slug").asText();
		assertThat(second).endsWith("-2");
		String slug = second.substring(0, second.length() - 2);
		mockMvc.perform(get("/api/v1/stores/slug-available?slug=" + slug)
				.header(HttpHeaders.AUTHORIZATION, bearer(user))).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.available").value(false))
				.andExpect(jsonPath("$.data.suggestions[0]").value(slug + "-3"));
		mockMvc.perform(get("/api/v1/stores/slug-available?slug=totally-free-" + unique(""))
				.header(HttpHeaders.AUTHORIZATION, bearer(user))).andExpect(jsonPath("$.data.available").value(true));
	}

	// ------------------------------------------------------------------ tenant isolation and roles

	@Test
	void anotherUserGets404OnEveryStoreRoute() throws Exception {
		Account alice = registerAndLogin();
		Account bob = registerAndLogin();
		String id = createStore(alice, "Alice Atelier");
		String auth = bearer(bob);
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/stores/" + id + "/summary").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isNotFound());
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Hacked\"}"))
				.andExpect(status().isNotFound());
		mockMvc.perform(patch("/api/v1/stores/" + id + "/locale").header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"fr\"}"))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"confirmName\":\"Alice Atelier\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(jsonPath("$.data.total").value(0));
		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(jsonPath("$.data.stores.length()").value(0));
		mockMvc.perform(get("/api/v1/stores/not-an-object-id").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/stores/" + id)).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
				.andExpect(jsonPath("$.data.identity.name").value("Alice Atelier"));
		mockMvc.perform(post("/api/v1/design/uniqueness").header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("design",
						presets.createDefaultDesign("perfume-beauty", "en", 4121)))))
				.andExpect(jsonPath("$.data.score").value(100));
	}

	@Test
	void rolesGateWhatAMemberMayDo() throws Exception {
		Account owner = registerAndLogin();
		Account support = registerAndLogin();
		Account manager = registerAndLogin();
		String id = createStore(owner, "Team Shop");
		memberRepository.save(StoreMemberDocument.builder().storeId(id).userId(support.id())
				.role(StoreRole.SUPPORT).build());
		memberRepository.save(StoreMemberDocument.builder().storeId(id).userId(manager.id())
				.role(StoreRole.MANAGER).build());
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(support)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value("SUPPORT"));
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(support))
				.contentType(MediaType.APPLICATION_JSON).content("{\"slogan\":\"nope\"}"))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(manager))
				.contentType(MediaType.APPLICATION_JSON).content("{\"slogan\":\"Updated by manager\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.identity.slogan").value("Updated by manager"));
		mockMvc.perform(patch("/api/v1/stores/" + id + "/locale").header(HttpHeaders.AUTHORIZATION, bearer(manager))
				.contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"fr\"}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(delete("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(manager))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"confirmName\":\"Team Shop\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(support)))
				.andExpect(jsonPath("$.data.items[0].role").value("SUPPORT"));
		mockMvc.perform(patch("/api/v1/stores/" + id + "/locale").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"fr\",\"currency\":\"EUR\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.identity.language").value("fr"))
				.andExpect(jsonPath("$.data.identity.currency").value("EUR"));
	}

	@Test
	void patchValidatesAndHonoursIfMatch() throws Exception {
		Account owner = registerAndLogin();
		String id = createStore(owner, "Patch Shop");
		MvcResult loaded = mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andReturn();
		String etag = loaded.getResponse().getHeader(HttpHeaders.ETAG);
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"slogan\":\"" + "y".repeat(81) + "\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("identity.slogan"));
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"not-an-email\"}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header(HttpHeaders.IF_MATCH, etag).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Patch Shop Renamed\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.identity.name").value("Patch Shop Renamed"))
				.andExpect(jsonPath("$.data.identity.logoDataUrl").value(org.hamcrest.Matchers.startsWith("data:image/svg+xml,")));
		mockMvc.perform(patch("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header(HttpHeaders.IF_MATCH, etag).contentType(MediaType.APPLICATION_JSON)
				.content("{\"slogan\":\"stale write\"}")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STALE_VERSION"));
	}

	@Test
	void currencyIsLockedOnceOrdersExist() throws Exception {
		Account owner = registerAndLogin();
		String id = createStore(owner, "Currency Shop");
		mockMvc.perform(patch("/api/v1/stores/" + id + "/locale").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"TND\"}")).andExpect(status().isOk());
		mongoOrders(id);
		mockMvc.perform(patch("/api/v1/stores/" + id + "/locale").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"EUR\"}"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CURRENCY_LOCKED"));
		mockMvc.perform(get("/api/v1/stores/" + id + "/summary").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.counts.orders").value(1));
	}

	@Autowired
	private org.springframework.data.mongodb.core.MongoTemplate mongo;

	private void mongoOrders(String storeId) {
		mongo.insert(new org.bson.Document("storeId", storeId).append("total", 10)
				.append("status", "pending").append("createdAt", new java.util.Date()), "orders");
	}

	@Test
	void softDeleteHidesTheStoreAndFreesItsDomain() throws Exception {
		Account owner = registerAndLogin();
		String domain = unique("gone") + ".com";
		String id = json(create(owner, storeBody("Doomed Shop", domain), UUID.randomUUID().toString())
				.andExpect(status().isAccepted()).andReturn()).at("/data/store/id").asText();
		String url = "/api/v1/stores/" + id;
		mockMvc.perform(delete(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirmName\":\"Wrong\",\"password\":\""
						+ PASSWORD + "\"}")).andExpect(status().isUnprocessableEntity());
		mockMvc.perform(delete(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirmName\":\"Doomed Shop\","
						+ "\"password\":\"Wrong-Pass-1!\"}")).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"));
		mockMvc.perform(delete(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
		mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isOk());
		mockMvc.perform(delete(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"confirmName\":\"Doomed Shop\",\"password\":\""
						+ PASSWORD + "\"}")).andExpect(status().isNoContent());
		mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/stores").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.total").value(0));
		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.stores.length()").value(0));
		StoreDocument stored = storeRepository.findById(id).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo("deleted");
		assertThat(stored.getPurgeAt()).isAfter(stored.getDeletedAt().plus(java.time.Duration.ofDays(29)));
		create(owner, storeBody("Reborn Shop", domain), UUID.randomUUID().toString())
				.andExpect(status().isAccepted());
	}

	@Test
	void listFiltersSearchesAndPaginates() throws Exception {
		Account owner = registerAndLogin();
		createStore(owner, "Zebra Goods");
		createStore(owner, "Apple Works");
		createStore(owner, "Mango Lane");
		mockMvc.perform(get("/api/v1/stores?pageSize=2&sort=name").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.total").value(3)).andExpect(jsonPath("$.data.totalPages").value(2))
				.andExpect(jsonPath("$.data.items[0].identity.name").value("Apple Works"))
				.andExpect(jsonPath("$.data.items[1].identity.name").value("Mango Lane"));
		mockMvc.perform(get("/api/v1/stores?q=zebra").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.total").value(1));
		mockMvc.perform(get("/api/v1/stores?status=suspended").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(jsonPath("$.data.total").value(0));
		mockMvc.perform(get("/api/v1/stores?sort=password").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isBadRequest());
	}

	// ------------------------------------------------------------------ demo seed

	@Test
	void demoSeedCreatesTheAdminAndEightStores() throws Exception {
		String token = login("admin@demo.store", "Demo-Admin-2026");
		MvcResult listed = mockMvc.perform(get("/api/v1/stores?pageSize=50").header(HttpHeaders.AUTHORIZATION,
				"Bearer " + token)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(8))
				.andReturn();
		JsonNode items = json(listed).at("/data/items");
		List<Integer> seeds = new java.util.ArrayList<>();
		items.forEach(item -> seeds.add(item.at("/design/seed").asInt()));
		assertThat(seeds).containsExactlyInAnyOrder(4121, 5290, 7314, 3188, 6402, 8821, 2276, 9153);
		items.forEach(item -> {
			assertThat(item.at("/counts/products").asInt()).isEqualTo(16);
			assertThat(item.at("/status").asText()).isEqualTo("live");
			assertThat(item.at("/domain/dnsStatus").asText()).isEqualTo("verified");
			assertThat(item.at("/role").asText()).isEqualTo("OWNER");
		});
		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(jsonPath("$.data.stores.length()").value(8));
	}
}
