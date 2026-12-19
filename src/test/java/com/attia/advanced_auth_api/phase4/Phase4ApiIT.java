package com.attia.advanced_auth_api.phase4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.service.LoggingMailService;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreMemberRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.team.StoreInvitationDocument;
import com.attia.advanced_auth_api.twofactor.Totp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Phase 4 contract: dashboard, notifications, search, design, settings, team, 2FA, audit and the role matrix. */
class Phase4ApiIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;
	@Autowired
	private StoreMemberRepository members;
	@Autowired
	private MongoTemplate mongo;
	@Autowired
	private LoggingMailService mail;

	private record Shop(Account owner, String id) {
		String admin() {
			return "/api/v1/stores/" + id;
		}

		String pub() {
			return "/api/v1/public/stores/" + id;
		}
	}

	// ------------------------------------------------------------------ helpers

	private Shop shop() throws Exception {
		Account owner = registerAndLogin();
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
		ObjectNode domain = body.putObject("domain");
		domain.put("name", "shop" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ".com");
		domain.put("mode", "bought-elsewhere");
		domain.put("registrar", "Cloudflare");
		body.set("design", mapper.valueToTree(presets.createDefaultDesign("perfume-beauty", "en", 4121)));
		body.put("productCount", 8);
		MvcResult created = mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isAccepted()).andReturn();
		return new Shop(owner, json(created).at("/data/store/id").asText());
	}

	private ResultActions send(MockHttpServletRequestBuilder request, Account account, Object body) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, bearer(account));
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
		}
		return mockMvc.perform(request);
	}

	private Account member(Shop shop, StoreRole role) throws Exception {
		Account account = registerAndLogin();
		members.save(StoreMemberDocument.builder().storeId(shop.id()).userId(account.id()).role(role).build());
		return account;
	}

	private JsonNode data(ResultActions actions) throws Exception {
		return json(actions.andReturn()).at("/data");
	}

	private DesignConfig design(long seed) {
		return presets.createDefaultDesign("perfume-beauty", "en", seed);
	}

	private String productId(Shop shop, String title, int stock) throws Exception {
		JsonNode categories = data(send(get(shop.admin() + "/categories"), shop.owner(), null));
		ObjectNode body = mapper.createObjectNode();
		body.put("title", title);
		body.put("description", "A fine product.");
		body.put("price", new BigDecimal("20.00"));
		body.put("stock", stock);
		body.put("sku", "SKU-" + UUID.randomUUID().toString().substring(0, 8));
		body.put("categoryId", categories.get(0).get("id").asText());
		body.put("status", "active");
		body.putArray("tags");
		return data(send(post(shop.admin() + "/products"), shop.owner(), body).andExpect(status().isCreated()))
				.get("id").asText();
	}

	private JsonNode placeOrder(Shop shop, String productId) throws Exception {
		ObjectNode body = mapper.createObjectNode();
		body.put("name", "Sara Trabelsi");
		body.put("email", "sara-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
		body.put("phone", "+216 20 123 456");
		body.put("address", "12 Rue de Marseille");
		body.put("city", "Tunis");
		body.put("postalCode", "1001");
		body.put("payment", "Cash on delivery");
		body.put("delivery", "standard");
		body.put("acceptTerms", true);
		body.putArray("lines").addObject().put("productId", productId).put("quantity", 1).putObject("selections");
		return json(mockMvc.perform(post(shop.pub() + "/orders").header("X-Forwarded-For", freshIp())
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isCreated()).andReturn()).at("/data");
	}

	private void insertOrder(Shop shop, long seq, String status, String total, int daysAgo, String productId,
			String title, int qty, String price) {
		Instant placed = LocalDate.now(ZoneOffset.UTC).minusDays(daysAgo).atTime(12, 0).toInstant(ZoneOffset.UTC);
		OrderDocument.Line line = new OrderDocument.Line();
		line.setProductId(productId);
		line.setTitle(title);
		line.setPrice(new BigDecimal(price));
		line.setQuantity(qty);
		mongo.insert(OrderDocument.builder().storeId(shop.id()).number("#F" + seq).seq(seq).status(status)
				.customerName("Fixture " + seq).email("f" + seq + "@example.com").total(new BigDecimal(total))
				.currency("USD").paymentStatus("unpaid").lines(new ArrayList<>(List.of(line))).placedAt(placed)
				.createdAt(placed).build());
	}

	// ------------------------------------------------------------------ K: KPI maths

	@Test
	void dashboardKpisDeltasSeriesAndEmptyRanges() throws Exception {
		Shop shop = shop();
		// nothing yet: zeros, one zero point per day, no delta to compare with
		JsonNode empty = data(send(get(shop.admin() + "/dashboard").param("range", "30d"), shop.owner(), null)
				.andExpect(status().isOk()));
		assertThat(empty.at("/overview/kpis/revenue").decimalValue()).isEqualByComparingTo("0");
		assertThat(empty.at("/overview/kpis/orders").asInt()).isZero();
		assertThat(empty.at("/overview/kpis/aov").decimalValue()).isEqualByComparingTo("0");
		assertThat(empty.at("/overview/deltas/revenue").isNull()).isTrue();
		assertThat(empty.at("/series")).hasSize(30);
		assertThat(empty.at("/series/0/revenue").decimalValue()).isEqualByComparingTo("0");
		assertThat(empty.at("/topProducts")).isEmpty();

		insertOrder(shop, 1, "confirmed", "100.00", 0, "pA", "Alpha", 2, "25.00");
		insertOrder(shop, 2, "pending", "50.00", 0, "pB", "Bravo", 1, "50.00");
		insertOrder(shop, 3, "delivered", "200.00", 5, "pC", "Charlie", 3, "50.00");
		insertOrder(shop, 4, "cancelled", "999.00", 0, "pA", "Alpha", 1, "25.00");
		insertOrder(shop, 5, "confirmed", "150.00", 40, "pA", "Alpha", 1, "25.00");

		JsonNode d = data(send(get(shop.admin() + "/dashboard").param("range", "30d"), shop.owner(), null));
		// the cancelled order is not revenue; 3 orders = 350, average 116.67
		assertThat(d.at("/overview/kpis/revenue").decimalValue()).isEqualByComparingTo("350.00");
		assertThat(d.at("/overview/kpis/orders").asInt()).isEqualTo(3);
		assertThat(d.at("/overview/kpis/aov").decimalValue()).isEqualByComparingTo("116.67");
		// previous 30 days hold only the 150.00 order
		assertThat(d.at("/overview/prev/revenue").decimalValue()).isEqualByComparingTo("150.00");
		assertThat(d.at("/overview/prev/orders").asInt()).isEqualTo(1);
		assertThat(d.at("/overview/deltas/revenue").asDouble()).isEqualTo(133.33);
		assertThat(d.at("/overview/deltas/orders").asDouble()).isEqualTo(200.0);
		assertThat(d.at("/overview/deltas/aov").asDouble()).isEqualTo(-22.22);
		assertThat(d.at("/overview/visitorsSimulated").asBoolean()).isFalse();
		// one point per day, last is today, zero days stay zero
		JsonNode series = d.at("/series");
		assertThat(series).hasSize(30);
		assertThat(series.get(29).get("date").asText()).isEqualTo(LocalDate.now(ZoneOffset.UTC).toString());
		assertThat(series.get(29).get("revenue").decimalValue()).isEqualByComparingTo("150.00");
		assertThat(series.get(29).get("orders").asInt()).isEqualTo(2);
		assertThat(series.get(24).get("revenue").decimalValue()).isEqualByComparingTo("200.00");
		assertThat(series.get(10).get("orders").asInt()).isZero();
		// top products by revenue: Charlie 150, then Alpha and Bravo (the cancelled line is ignored)
		assertThat(d.at("/topProducts/0/title").asText()).isEqualTo("Charlie");
		assertThat(d.at("/topProducts/0/revenue").decimalValue()).isEqualByComparingTo("150.00");
		assertThat(d.at("/topProducts/0/units").asInt()).isEqualTo(3);
		// pending list: only the pending order
		assertThat(d.at("/pending")).hasSize(1);
		assertThat(d.at("/pending/0/number").asText()).isEqualTo("#F2");

		// range toggle: 7 days returns 7 points; a window with no orders is all zero
		assertThat(data(send(get(shop.admin() + "/analytics/revenue-series").param("range", "7d"), shop.owner(),
				null))).hasSize(7);
		JsonNode quiet = data(send(get(shop.admin() + "/analytics/overview").param("from", "2020-01-01")
				.param("to", "2020-01-10"), shop.owner(), null));
		assertThat(quiet.at("/kpis/orders").asInt()).isZero();
		assertThat(quiet.at("/deltas/orders").isNull()).isTrue();
		send(get(shop.admin() + "/analytics/overview").param("range", "5d"), shop.owner(), null)
				.andExpect(status().isBadRequest());

		// low stock and CSV
		productId(shop, "Almost gone", 2);
		JsonNode low = data(send(get(shop.admin() + "/analytics/low-stock").param("threshold", "5"), shop.owner(),
				null));
		assertThat(low.toString()).contains("Almost gone");
		MvcResult csv = send(get(shop.admin() + "/analytics/export").param("report", "orders").param("range", "30d"),
				shop.owner(), null).andExpect(status().isOk()).andReturn();
		assertThat(csv.getResponse().getContentAsString()).startsWith("number,placedAt").contains("#F3");
	}

	// ------------------------------------------------------------------ S: notifications, SSE, search

	@Test
	void bellSseAndPalette() throws Exception {
		Shop shop = shop();
		String title = "Searchable " + UUID.randomUUID().toString().substring(0, 6);
		String product = productId(shop, title, 5);

		MvcResult stream = mockMvc.perform(get(shop.admin() + "/notifications/stream")
				.header(HttpHeaders.AUTHORIZATION, bearer(shop.owner())).accept(MediaType.TEXT_EVENT_STREAM))
				.andExpect(request().asyncStarted()).andReturn();
		JsonNode order = placeOrder(shop, product);
		long deadline = System.currentTimeMillis() + 5000;
		while (!stream.getResponse().getContentAsString().contains("order.new")
				&& System.currentTimeMillis() < deadline) {
			Thread.sleep(50);
		}
		String sse = stream.getResponse().getContentAsString();
		assertThat(sse).contains("event:order.new").contains("New order " + order.at("/number").asText());

		JsonNode bell = data(send(get(shop.admin() + "/notifications").param("unread", "true"), shop.owner(), null));
		assertThat(bell.at("/unread").asInt()).isEqualTo(1);
		String id = bell.at("/items/0/id").asText();
		assertThat(bell.at("/items/0/type").asText()).isEqualTo("order.new");
		send(post(shop.admin() + "/notifications/" + id + "/read"), shop.owner(), null)
				.andExpect(status().isNoContent());
		assertThat(data(send(get(shop.admin() + "/notifications"), shop.owner(), null)).at("/unread").asInt())
				.isZero();
		placeOrder(shop, product);
		assertThat(data(send(post(shop.admin() + "/notifications/read-all"), shop.owner(), null)).at("/marked")
				.asInt()).isEqualTo(1);
		send(post(shop.admin() + "/notifications/" + "0".repeat(24) + "/read"), shop.owner(), null)
				.andExpect(status().isNotFound());

		// S-05: grouped results; the typed text is never a regex
		JsonNode found = data(send(get(shop.admin() + "/search").param("q", title.substring(0, 12)), shop.owner(),
				null));
		assertThat(found.at("/products/0/title").asText()).isEqualTo(title);
		JsonNode byNumber = data(send(get(shop.admin() + "/search").param("q", order.at("/number").asText()),
				shop.owner(), null));
		assertThat(byNumber.at("/orders")).hasSize(1);
		JsonNode regex = data(send(get(shop.admin() + "/search").param("q", ".*"), shop.owner(), null));
		assertThat(regex.at("/products")).isEmpty();
		assertThat(regex.at("/orders")).isEmpty();
		JsonNode pages = data(send(get(shop.admin() + "/search").param("q", "ship").param("types", "pages,actions"),
				shop.owner(), null));
		assertThat(pages.at("/pages/0/id").asText()).isEqualTo("shipping");
		assertThat(pages.at("/products")).isEmpty();
	}

	// ------------------------------------------------------------------ Q: design

	@Test
	void draftAutosaveEtagPublishHistoryRestoreAndPreview() throws Exception {
		Shop shop = shop();
		JsonNode state = data(send(get(shop.admin() + "/design"), shop.owner(), null));
		int published = state.at("/published/version").asInt();
		assertThat(state.at("/draft").isNull()).isTrue();
		String livePalette = state.at("/published/config/palette/primary").asText();

		// first autosave creates the draft and returns an ETag
		DesignConfig edit = design(4121);
		edit.getContent().setHeroTitle("A brand new headline");
		MvcResult saved = send(put(shop.admin() + "/design/draft"), shop.owner(), edit)
				.andExpect(status().isNoContent()).andExpect(header().exists("ETag")).andReturn();
		String etag = saved.getResponse().getHeader("ETag");
		assertThat(data(send(get(shop.admin() + "/design"), shop.owner(), null)).at("/draft/config/content/heroTitle")
				.asText()).isEqualTo("A brand new headline");

		// the storefront still serves the published design
		mockMvc.perform(get(shop.pub() + "/config")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.design.content.heroTitle").value(Matchers.not("A brand new headline")));

		// autosave with the right ETag moves it on; the old ETag is now stale
		edit.getContent().setHeroTitle("Second headline");
		MvcResult second = send(put(shop.admin() + "/design/draft").header("If-Match", etag), shop.owner(), edit)
				.andExpect(status().isNoContent()).andReturn();
		String etag2 = second.getResponse().getHeader("ETag");
		assertThat(etag2).isNotEqualTo(etag);
		send(put(shop.admin() + "/design/draft").header("If-Match", etag), shop.owner(), edit)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		// an invalid design is refused with the field that is wrong
		DesignConfig broken = design(4121);
		broken.getShape().setRadius(99);
		send(put(shop.admin() + "/design/draft").header("If-Match", etag2), shop.owner(), broken)
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

		// E-07 preview token shows the draft on the public API; another store ignores it
		JsonNode token = data(send(post("/api/v1/design/preview-token"), shop.owner(),
				mapper.createObjectNode().put("storeId", shop.id())).andExpect(status().isOk()));
		mockMvc.perform(get(shop.pub() + "/config").param("preview", token.get("token").asText()))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.data.design.content.heroTitle").value("Second headline"));
		Shop other = shop();
		mockMvc.perform(get(other.pub() + "/config").param("preview", token.get("token").asText()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.design.content.heroTitle").value(Matchers.not("Second headline")));
		mockMvc.perform(get(shop.pub() + "/config").param("preview", "garbage"))
				.andExpect(jsonPath("$.data.design.content.heroTitle").value(Matchers.not("Second headline")));

		// Q-04 publish: the storefront changes, the old version is history, a second publish has nothing to do
		JsonNode result = data(send(post(shop.admin() + "/design/publish"), shop.owner(),
				mapper.createObjectNode().put("note", "Spring launch")).andExpect(status().isOk()));
		assertThat(result.get("version").asInt()).isGreaterThan(published);
		mockMvc.perform(get(shop.pub() + "/config"))
				.andExpect(jsonPath("$.data.design.content.heroTitle").value("Second headline"));
		send(post(shop.admin() + "/design/publish"), shop.owner(), null).andExpect(status().isConflict());
		JsonNode history = data(send(get(shop.admin() + "/design/history"), shop.owner(), null));
		assertThat(history).hasSize(2);
		assertThat(history.get(0).get("state").asText()).isEqualTo("published");
		assertThat(history.get(0).get("note").asText()).isEqualTo("Spring launch");
		assertThat(history.get(1).get("state").asText()).isEqualTo("archived");
		assertThat(history.get(1).get("version").asInt()).isEqualTo(published);

		// Q-07 restore copies the old version into a draft and does not touch the live design
		JsonNode restored = data(send(post(shop.admin() + "/design/history/" + published + "/restore"), shop.owner(),
				null).andExpect(status().isOk()));
		assertThat(restored.at("/draft/config/content/heroTitle").asText()).isNotEqualTo("Second headline");
		mockMvc.perform(get(shop.pub() + "/config"))
				.andExpect(jsonPath("$.data.design.content.heroTitle").value("Second headline"));
		assertThat(data(send(get(shop.admin() + "/design/history/" + published), shop.owner(), null))
				.at("/config/palette/primary").asText()).isEqualTo(livePalette);
		send(get(shop.admin() + "/design/history/999"), shop.owner(), null).andExpect(status().isNotFound());
		// with ?publish=true it goes live straight away
		send(post(shop.admin() + "/design/history/" + published + "/restore").param("publish", "true"), shop.owner(),
				null).andExpect(status().isOk());
		mockMvc.perform(get(shop.pub() + "/config"))
				.andExpect(jsonPath("$.data.design.content.heroTitle").value(Matchers.not("Second headline")));

		// Q-03 discard drops unpublished edits only
		send(put(shop.admin() + "/design/draft"), shop.owner(), edit).andExpect(status().isNoContent());
		send(delete(shop.admin() + "/design/draft"), shop.owner(), null).andExpect(status().isNoContent());
		assertThat(data(send(get(shop.admin() + "/design"), shop.owner(), null)).at("/draft").isNull()).isTrue();

		// Q-09 copy edit goes live as a new version at once
		send(patch(shop.admin() + "/design/content"), shop.owner(),
				mapper.createObjectNode().put("announcement", "Free shipping this week")).andExpect(status().isOk());
		mockMvc.perform(get(shop.pub() + "/config"))
				.andExpect(jsonPath("$.data.design.content.announcement").value("Free shipping this week"));
	}

	@Test
	void publishBlocksLowContrastUnlessTheOwnerForcesIt() throws Exception {
		Shop shop = shop();
		Account manager = member(shop, StoreRole.MANAGER);
		DesignConfig bad = design(4121);
		bad.getPalette().setText(bad.getPalette().getBackground());
		send(put(shop.admin() + "/design/draft"), manager, bad).andExpect(status().isNoContent());

		send(post(shop.admin() + "/design/publish"), manager, null).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("CONTRAST_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("design.palette.text"));
		// ?force is an owner privilege; a manager still gets the 422
		send(post(shop.admin() + "/design/publish").param("force", "true"), manager, null)
				.andExpect(status().isUnprocessableEntity());
		send(post(shop.admin() + "/design/publish").param("force", "true"), shop.owner(), null)
				.andExpect(status().isOk());

		// E-05
		JsonNode ok = data(send(post("/api/v1/design/validate"), shop.owner(), design(4121)));
		assertThat(ok.get("valid").asBoolean()).isTrue();
		DesignConfig wrong = design(4121);
		wrong.getShape().setRadius(99);
		wrong.getTypography().setLineHeight(3);
		JsonNode bad2 = data(send(post("/api/v1/design/validate"), shop.owner(), wrong));
		assertThat(bad2.get("valid").asBoolean()).isFalse();
		assertThat(bad2.get("errors").toString()).contains("design.shape.radius").contains("lineHeight");
		JsonNode lowContrast = data(send(post("/api/v1/design/validate"), shop.owner(), bad));
		assertThat(lowContrast.get("valid").asBoolean()).isFalse();
	}

	// ------------------------------------------------------------------ R: settings

	@Test
	void settingsCommercePagesAndSanitising() throws Exception {
		Shop shop = shop();
		JsonNode before = data(send(get(shop.admin() + "/settings"), shop.owner(), null));
		assertThat(before.at("/identity/name").asText()).startsWith("Atelier ");

		JsonNode after = data(send(patch(shop.admin() + "/settings/commerce"), shop.owner(), mapper.createObjectNode()
				.put("taxRate", 21).put("shippingFlatRate", 9.5).put("freeShippingOver", 80)
				.put("pickupEnabled", false).put("checkoutStyle", "three-step")).andExpect(status().isOk()));
		assertThat(after.at("/settings/taxRate").asDouble()).isEqualTo(21.0);
		assertThat(after.at("/settings/pickupEnabled").asBoolean()).isFalse();
		// the storefront reads it at once
		mockMvc.perform(get(shop.pub() + "/config")).andExpect(jsonPath("$.data.settings.taxRate").value(21.0))
				.andExpect(jsonPath("$.data.settings.checkoutStyle").value("three-step"));
		for (ObjectNode bad : List.of(mapper.createObjectNode().put("taxRate", 101),
				mapper.createObjectNode().put("shippingFlatRate", -1),
				mapper.createObjectNode().put("checkoutStyle", "five-step"))) {
			send(patch(shop.admin() + "/settings/commerce"), shop.owner(), bad).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		}
		ObjectNode noMethods = mapper.createObjectNode();
		noMethods.putArray("paymentMethods");
		send(patch(shop.admin() + "/settings/commerce"), shop.owner(), noMethods).andExpect(status().isBadRequest());

		JsonNode general = data(send(patch(shop.admin() + "/settings/general"), shop.owner(), mapper.createObjectNode()
				.put("footerText", "Made in Tunis").put("notificationEmail", "Ops@Example.com"))
				.andExpect(status().isOk()));
		assertThat(general.at("/settings/footerText").asText()).isEqualTo("Made in Tunis");
		assertThat(general.at("/settings/notificationEmail").asText()).isEqualTo("ops@example.com");
		send(patch(shop.admin() + "/settings/general"), shop.owner(),
				mapper.createObjectNode().put("notificationEmail", "not-an-email")).andExpect(status().isBadRequest());

		// R-05: scripts, handlers and javascript: links never reach the storefront
		String dirty = "<h2>Who we are</h2><p onclick=\"steal()\">Hello <b>there</b></p><script>alert(1)</script>"
				+ "<a href=\"javascript:alert(1)\">bad</a><a href=\"https://example.com\">good</a><img src=x onerror=y>";
		JsonNode page = data(send(put(shop.admin() + "/settings/pages/about"), shop.owner(),
				mapper.createObjectNode().put("content", dirty).put("title", "Our story").put("visible", true))
				.andExpect(status().isOk()));
		assertThat(page.get("content").asText()).contains("<h2>Who we are</h2>").contains("<b>there</b>")
				.contains("https://example.com").doesNotContain("script").doesNotContain("onclick")
				.doesNotContain("javascript:").doesNotContain("onerror").doesNotContain("<img");
		mockMvc.perform(get(shop.pub() + "/pages/about")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.title").value("Our story"))
				.andExpect(jsonPath("$.data.body").value(Matchers.not(Matchers.containsString("script"))));
		send(put(shop.admin() + "/settings/pages/nonsense"), shop.owner(),
				mapper.createObjectNode().put("content", "x")).andExpect(status().isNotFound());

		// hide a page, then reorder the footer
		send(put(shop.admin() + "/settings/pages/about"), shop.owner(),
				mapper.createObjectNode().put("content", "Hello").put("visible", false)).andExpect(status().isOk());
		mockMvc.perform(get(shop.pub() + "/pages/about")).andExpect(status().isNotFound());
		ObjectNode order = mapper.createObjectNode();
		ArrayNode ids = order.putArray("pages");
		ids.add("faq").add("contact").add("about");
		JsonNode ordered = data(send(put(shop.admin() + "/settings/pages"), shop.owner(), order)
				.andExpect(status().isOk()));
		assertThat(ordered.get(0).get("id").asText()).isEqualTo("faq");
		assertThat(ordered.get(0).get("visible").asBoolean()).isTrue();
		boolean shippingHidden = false;
		for (JsonNode p : ordered) {
			if (p.get("id").asText().equals("shipping")) {
				shippingHidden = !p.get("visible").asBoolean();
			}
		}
		assertThat(shippingHidden).isTrue();
		ObjectNode dupes = mapper.createObjectNode();
		dupes.putArray("pages").add("faq").add("faq");
		send(put(shop.admin() + "/settings/pages"), shop.owner(), dupes).andExpect(status().isBadRequest());
	}

	// ------------------------------------------------------------------ R: team

	@Test
	void invitationFlowRolesAndTheLastOwner() throws Exception {
		Shop shop = shop();
		String email = "new-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		Account invitee = registerAndLogin(email);

		send(post(shop.admin() + "/team/invitations"), shop.owner(),
				mapper.createObjectNode().put("email", email).put("role", "OWNER")).andExpect(status().isBadRequest());
		JsonNode invited = data(send(post(shop.admin() + "/team/invitations"), shop.owner(),
				mapper.createObjectNode().put("email", email).put("role", "MANAGER")).andExpect(status().isCreated()));
		assertThat(invited.get("status").asText()).isEqualTo("invited");
		String link = mail.latest(email, "team-invitation").orElseThrow().link();
		String token = link.substring(link.indexOf("token=") + 6);
		// still outside: no access before accepting
		send(get(shop.admin() + "/design"), invitee, null).andExpect(status().isNotFound());
		// another account cannot use the token, the invitee sees it listed
		send(post("/api/v1/account/invitations/" + token + "/accept"), registerAndLogin(), null)
				.andExpect(status().isNotFound());
		assertThat(data(send(get("/api/v1/account/invitations"), invitee, null)).get(0).get("storeId").asText())
				.isEqualTo(shop.id());
		send(post("/api/v1/account/invitations/" + token + "/accept"), invitee, null).andExpect(status().isOk());
		// the token is single use
		send(post("/api/v1/account/invitations/" + token + "/accept"), invitee, null)
				.andExpect(status().isNotFound());
		send(get(shop.admin() + "/design"), invitee, null).andExpect(status().isOk());
		JsonNode team = data(send(get(shop.admin() + "/team"), shop.owner(), null));
		assertThat(team).hasSize(2);
		assertThat(team.toString()).contains(email).contains("\"role\":\"MANAGER\"");

		// a manager sees the team but cannot change it
		send(get(shop.admin() + "/team"), invitee, null).andExpect(status().isOk());
		send(post(shop.admin() + "/team/invitations"), invitee,
				mapper.createObjectNode().put("email", "x@example.com").put("role", "SUPPORT"))
				.andExpect(status().isForbidden());
		send(get(shop.admin() + "/security"), invitee, null).andExpect(status().isForbidden());
		String ownerMember = null;
		String inviteeMember = null;
		for (JsonNode m : team) {
			if (m.get("role").asText().equals("OWNER")) {
				ownerMember = m.get("id").asText();
			} else {
				inviteeMember = m.get("id").asText();
			}
		}
		// the last owner can be neither demoted nor removed
		send(patch(shop.admin() + "/team/" + ownerMember), shop.owner(),
				mapper.createObjectNode().put("role", "MANAGER")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("LAST_OWNER"));
		send(delete(shop.admin() + "/team/" + ownerMember), shop.owner(), null).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("LAST_OWNER"));
		// the invitee (a manager) cannot promote; the owner makes them an owner, then may step down
		send(patch(shop.admin() + "/team/" + inviteeMember), invitee, mapper.createObjectNode().put("role", "OWNER"))
				.andExpect(status().isForbidden());
		send(patch(shop.admin() + "/team/" + inviteeMember), shop.owner(),
				mapper.createObjectNode().put("role", "OWNER")).andExpect(status().isOk());
		send(patch(shop.admin() + "/team/" + ownerMember), invitee, mapper.createObjectNode().put("role", "SUPPORT"))
				.andExpect(status().isOk());
		send(get(shop.admin() + "/team"), shop.owner(), null).andExpect(status().isForbidden());
		send(delete(shop.admin() + "/team/" + inviteeMember), invitee, null).andExpect(status().isConflict());

		// invitations: resend, revoke, decline, expiry
		String second = "later-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		String pendingId = data(send(post(shop.admin() + "/team/invitations"), invitee,
				mapper.createObjectNode().put("email", second).put("role", "SUPPORT"))).get("id").asText();
		send(post(shop.admin() + "/team/" + pendingId + "/resend-invitation"), invitee, null)
				.andExpect(status().isOk());
		send(delete(shop.admin() + "/team/" + pendingId), invitee, null).andExpect(status().isNoContent());
		assertThat(data(send(get(shop.admin() + "/team"), invitee, null))).hasSize(2);
		Account decliner = registerAndLogin("decline-" + UUID.randomUUID().toString().substring(0, 6)
				+ "@example.com");
		send(post(shop.admin() + "/team/invitations"), invitee,
				mapper.createObjectNode().put("email", decliner.email()).put("role", "SUPPORT"))
				.andExpect(status().isCreated());
		String listed = data(send(get("/api/v1/account/invitations"), decliner, null)).get(0).get("id").asText();
		send(post("/api/v1/account/invitations/" + listed + "/decline"), decliner, null)
				.andExpect(status().isNoContent());
		assertThat(data(send(get("/api/v1/account/invitations"), decliner, null))).isEmpty();
		Account late = registerAndLogin("late-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
		send(post(shop.admin() + "/team/invitations"), invitee,
				mapper.createObjectNode().put("email", late.email()).put("role", "SUPPORT"))
				.andExpect(status().isCreated());
		String lateLink = mail.latest(late.email(), "team-invitation").orElseThrow().link();
		mongo.updateFirst(Query.query(Criteria.where("email").is(late.email())),
				new Update().set("expiresAt", Instant.now().minus(1, ChronoUnit.HOURS)),
				StoreInvitationDocument.class);
		send(post("/api/v1/account/invitations/" + lateLink.substring(lateLink.indexOf("token=") + 6) + "/accept"),
				late, null).andExpect(status().isGone());
	}

	// ------------------------------------------------------------------ roles and tenants

	@Test
	void roleMatrixAndTenantIsolation() throws Exception {
		Shop shop = shop();
		Account manager = member(shop, StoreRole.MANAGER);
		Account support = member(shop, StoreRole.SUPPORT);
		Account stranger = registerAndLogin();
		DesignConfig design = design(4121);
		ObjectNode tax = mapper.createObjectNode().put("taxRate", 5);

		// reads: every role; strangers get 404 whatever they try
		for (String path : List.of("/dashboard", "/design", "/settings", "/settings/pages", "/notifications",
				"/search?q=a", "/design/history", "/analytics/low-stock")) {
			send(get(shop.admin() + path), shop.owner(), null).andExpect(status().isOk());
			send(get(shop.admin() + path), manager, null).andExpect(status().isOk());
			send(get(shop.admin() + path), support, null).andExpect(status().isOk());
			send(get(shop.admin() + path), stranger, null).andExpect(status().isNotFound());
		}
		for (String path : List.of("/team", "/security", "/audit-log")) {
			send(get(shop.admin() + path), stranger, null).andExpect(status().isNotFound());
		}
		send(put(shop.admin() + "/design/draft"), stranger, design).andExpect(status().isNotFound());
		send(patch(shop.admin() + "/settings/commerce"), stranger, tax).andExpect(status().isNotFound());
		send(post(shop.admin() + "/team/invitations"), stranger,
				mapper.createObjectNode().put("email", "a@b.co").put("role", "SUPPORT"))
				.andExpect(status().isNotFound());
		send(get(shop.admin() + "/notifications/stream"), stranger, null).andExpect(status().isNotFound());

		// writes: manager yes, support no
		send(put(shop.admin() + "/design/draft"), support, design).andExpect(status().isForbidden());
		send(post(shop.admin() + "/design/publish"), support, null).andExpect(status().isForbidden());
		send(patch(shop.admin() + "/design/content"), support, mapper.createObjectNode().put("heroTitle", "x"))
				.andExpect(status().isForbidden());
		send(patch(shop.admin() + "/settings/commerce"), support, tax).andExpect(status().isForbidden());
		send(put(shop.admin() + "/settings/pages/about"), support, mapper.createObjectNode().put("content", "x"))
				.andExpect(status().isForbidden());
		send(get(shop.admin() + "/analytics/export").param("report", "orders"), support, null)
				.andExpect(status().isForbidden());
		send(put(shop.admin() + "/design/draft"), manager, design).andExpect(status().isNoContent());
		send(patch(shop.admin() + "/settings/commerce"), manager, tax).andExpect(status().isOk());
		send(get(shop.admin() + "/analytics/export").param("report", "orders"), manager, null)
				.andExpect(status().isOk());

		// owner-only: security, audit log; the team list needs manager
		for (Account who : List.of(manager, support)) {
			send(get(shop.admin() + "/security"), who, null).andExpect(status().isForbidden());
			send(get(shop.admin() + "/audit-log"), who, null).andExpect(status().isForbidden());
			send(patch(shop.admin() + "/security/two-factor-required"), who,
					mapper.createObjectNode().put("required", false)).andExpect(status().isForbidden());
		}
		send(get(shop.admin() + "/team"), support, null).andExpect(status().isForbidden());
		send(get(shop.admin() + "/team"), manager, null).andExpect(status().isOk());
		send(get(shop.admin() + "/security"), shop.owner(), null).andExpect(status().isOk());

		// the audit trail recorded the writes above (it is written asynchronously)
		JsonNode log = null;
		long deadline = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < deadline) {
			log = data(send(get(shop.admin() + "/audit-log").param("action", "SETTINGS_CHANGED"), shop.owner(), null)
					.andExpect(status().isOk()));
			if (log.at("/total").asInt() >= 1) {
				break;
			}
			Thread.sleep(100);
		}
		assertThat(log.at("/total").asInt()).isGreaterThanOrEqualTo(1);
		assertThat(log.at("/items/0/actorId").asText()).isEqualTo(manager.id());
		send(get(shop.admin() + "/audit-log").param("action", "NOT_AN_ACTION"), shop.owner(), null)
				.andExpect(status().isBadRequest());
	}

	// ------------------------------------------------------------------ A: two-factor

	@Test
	void totpEnableLoginRecoveryCodesAndDisable() throws Exception {
		Shop shop = shop();
		Account owner = shop.owner();
		// the store may only require 2FA once the owner has it
		send(patch(shop.admin() + "/security/two-factor-required"), owner,
				mapper.createObjectNode().put("required", true)).andExpect(status().isUnprocessableEntity());

		JsonNode setup = data(send(post("/api/v1/auth/2fa/setup"), owner, null).andExpect(status().isOk()));
		String secret = setup.get("secret").asText();
		assertThat(setup.get("otpauthUri").asText()).startsWith("otpauth://totp/").contains("secret=" + secret);
		assertThat(setup.get("qrPngBase64").asText()).startsWith("iVBOR");
		// the secret is stored encrypted, never in clear
		String stored = mongo.findById(owner.id(), UserDocument.class).getTwoFactorPendingSecretEnc();
		assertThat(stored).isNotBlank().doesNotContain(secret);

		long step = Totp.stepAt(Instant.now().getEpochSecond());
		send(post("/api/v1/auth/2fa/enable"), owner, mapper.createObjectNode().put("code", "000000"))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("TWO_FACTOR_INVALID"));
		JsonNode enabled = data(send(post("/api/v1/auth/2fa/enable"), owner,
				mapper.createObjectNode().put("code", Totp.code(secret, step - 1))).andExpect(status().isOk()));
		List<String> recovery = new ArrayList<>();
		enabled.get("recoveryCodes").forEach(c -> recovery.add(c.asText()));
		assertThat(recovery).hasSize(10).doesNotHaveDuplicates();
		assertThat(data(send(get("/api/v1/auth/me"), owner, null)).get("twoFactorEnabled").asBoolean()).isTrue();
		send(patch(shop.admin() + "/security/two-factor-required"), owner,
				mapper.createObjectNode().put("required", true)).andExpect(status().isOk());

		// password alone no longer signs in: a challenge comes back, with no cookie
		MvcResult first = passwordLogin(owner);
		assertThat(first.getResponse().getHeader("Set-Cookie")).isNull();
		assertThat(json(first).at("/data/twoFactorRequired").asBoolean()).isTrue();
		assertThat(json(first).at("/data/accessToken").isMissingNode()
				|| json(first).at("/data/accessToken").isNull()).isTrue();
		String challenge = json(first).at("/data/challengeToken").asText();

		// wrong code, a forged challenge and a valid code
		twoFactorLogin(challenge, "123456", null).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("TWO_FACTOR_INVALID"));
		twoFactorLogin("forged.token", Totp.code(secret, step), null).andExpect(status().isUnauthorized());
		MvcResult ok = twoFactorLogin(challenge, Totp.code(secret, step), null).andExpect(status().isOk())
				.andReturn();
		assertThat(ok.getResponse().getHeader("Set-Cookie")).contains("refresh_token=");
		assertThat(json(ok).at("/data/accessToken").asText()).isNotBlank();
		// the same code cannot be replayed
		twoFactorLogin(newChallenge(owner), Totp.code(secret, step), null).andExpect(status().isUnauthorized());

		// a recovery code works once
		String code = recovery.get(0);
		twoFactorLogin(newChallenge(owner), null, code).andExpect(status().isOk());
		twoFactorLogin(newChallenge(owner), null, code).andExpect(status().isUnauthorized());
		twoFactorLogin(newChallenge(owner), null, recovery.get(1).toUpperCase()).andExpect(status().isOk());

		// regenerating replaces them all
		JsonNode fresh = data(send(post("/api/v1/auth/2fa/recovery-codes"), owner,
				mapper.createObjectNode().put("code", Totp.code(secret, step + 1))).andExpect(status().isOk()));
		assertThat(fresh.get("recoveryCodes")).hasSize(10);
		twoFactorLogin(newChallenge(owner), null, recovery.get(2)).andExpect(status().isUnauthorized());

		// disabling needs the password and a code
		send(post("/api/v1/auth/2fa/disable"), owner,
				mapper.createObjectNode().put("password", "wrong").put("code", "111111"))
				.andExpect(status().isBadRequest());
		send(post("/api/v1/auth/2fa/disable"), owner,
				mapper.createObjectNode().put("password", PASSWORD).put("code", "111111"))
				.andExpect(status().isUnauthorized());
		// a lost phone: a recovery code can switch it off too
		send(post("/api/v1/auth/2fa/disable"), owner, mapper.createObjectNode().put("password", PASSWORD)
				.put("recoveryCode", fresh.get("recoveryCodes").get(0).asText())).andExpect(status().isNoContent());
		assertThat(data(send(get("/api/v1/auth/me"), owner, null)).get("twoFactorEnabled").asBoolean()).isFalse();
		// plain password login works again
		assertThat(login(owner.email(), PASSWORD)).isNotBlank();
	}

	private MvcResult passwordLogin(Account account) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/login").header("X-Forwarded-For", freshIp())
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(Map.of("email", account.email(), "password", PASSWORD))))
				.andExpect(status().isOk()).andReturn();
	}

	private String newChallenge(Account account) throws Exception {
		return json(passwordLogin(account)).at("/data/challengeToken").asText();
	}

	private ResultActions twoFactorLogin(String challenge, String code, String recovery) throws Exception {
		ObjectNode body = mapper.createObjectNode().put("challengeToken", challenge);
		if (code != null) {
			body.put("code", code);
		}
		if (recovery != null) {
			body.put("recoveryCode", recovery);
		}
		return mockMvc.perform(post("/api/v1/auth/login/2fa").header("X-Forwarded-For", freshIp())
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
	}
}
