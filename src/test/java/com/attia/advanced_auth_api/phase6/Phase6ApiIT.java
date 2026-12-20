package com.attia.advanced_auth_api.phase6;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.analytics.AnalyticsDailyDocument;
import com.attia.advanced_auth_api.analytics.AnalyticsEventDocument;
import com.attia.advanced_auth_api.analytics.EventRollup;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.service.LoggingMailService;
import com.attia.advanced_auth_api.webhook.WebhookSigner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Phase 6 contract: shoppers, carts, wishlists, engagement, analytics, super-admin, webhooks and GDPR. A fast
 * webhook back-off and private targets are allowed here only; production refuses both.
 */
@TestPropertySource(properties = {"webhooks.allow-private-targets=true", "webhooks.poll-ms=200",
		"webhooks.backoff-base-seconds=1", "webhooks.max-attempts=4", "engagement.stock-alert-sweep-ms=500",
		"webhooks.inbound-secrets.mail=inbound-mail-secret"})
class Phase6ApiIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;
	@Autowired
	private MongoTemplate mongo;
	@Autowired
	private LoggingMailService mail;
	@Autowired
	private EventRollup rollup;

	private record Shop(Account owner, String id) {
		String admin() {
			return "/api/v1/stores/" + id;
		}

		String pub() {
			return "/api/v1/public/stores/" + id;
		}
	}

	private record Product(String id, String slug) {
	}

	private record Shopper(String id, String email, String token) {
	}

	@Test
	void publicReadsAreCachedAndRefreshAfterWrites() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Cached candle", 5);
		String url = shop.pub() + "/products/" + p.slug();
		JsonNode first = data(pub(get(url), freshIp(), null));
		assertThat(first.at("/product/price").decimalValue()).isEqualByComparingTo("20.00");
		// a merchant price change shows on the very next read, not after the cache expires
		send(patch(shop.admin() + "/products/" + p.id()), shop.owner(), mapper.createObjectNode().put("price", 31))
				.andExpect(status().isOk());
		assertThat(data(pub(get(url), freshIp(), null)).at("/product/price").decimalValue())
				.isEqualByComparingTo("31");
		// an order is visible at once where it matters (add-to-cart), and listings catch up within the cache TTL
		placeOrder(shop, p, "cache-" + UUID.randomUUID() + "@example.com");
		assertThat(data(pub(get(url + "/availability"), freshIp(), null)).at("/stock").asInt()).isEqualTo(4);
		// an unchanged read answers 304 for the same ETag
		String etag = pub(get(url), freshIp(), null).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		pub(get(url).header(HttpHeaders.IF_NONE_MATCH, etag), freshIp(), null).andExpect(status().isNotModified());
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
		body.put("productCount", 0);
		MvcResult created = mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant")
				.header(HttpHeaders.AUTHORIZATION, bearer(owner)).header("Idempotency-Key", UUID.randomUUID()
						.toString()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
								body))).andExpect(status().isAccepted()).andReturn();
		return new Shop(owner, json(created).at("/data/store/id").asText());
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

	private Product product(Shop shop, String title, int stock) throws Exception {
		JsonNode categories = data(send(get(shop.admin() + "/categories"), shop.owner(), null));
		ObjectNode body = mapper.createObjectNode();
		body.put("title", title);
		body.put("description", "A fine product.");
		body.put("price", new BigDecimal("20.00"));
		body.put("stock", stock);
		body.put("sku", "SKU-" + UUID.randomUUID().toString().substring(0, 8));
		if (categories.size() > 0) {
			body.put("categoryId", categories.get(0).get("id").asText());
		}
		body.put("status", "active");
		body.putArray("tags");
		JsonNode created = data(send(post(shop.admin() + "/products"), shop.owner(), body).andExpect(status()
				.isCreated()));
		return new Product(created.get("id").asText(), created.get("slug").asText());
	}

	private ResultActions pub(MockHttpServletRequestBuilder request, String ip, Object body) throws Exception {
		request.header("X-Forwarded-For", ip);
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
		}
		return mockMvc.perform(request);
	}

	private Shopper register(Shop shop) throws Exception {
		return register(shop, "shopper-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");
	}

	/** U-01 answers with the profile only (like A-01); the session starts with U-02. */
	private Shopper register(Shop shop, String email) throws Exception {
		JsonNode created = data(pub(post(shop.pub() + "/account/register"), freshIp(), Map.of("name",
				"Sara Trabelsi", "email", email, "password", PASSWORD)).andExpect(status().isCreated()));
		JsonNode session = data(pub(post(shop.pub() + "/account/login"), freshIp(), Map.of("email", email,
				"password", PASSWORD)).andExpect(status().isOk()));
		return new Shopper(created.at("/id").asText(), email, session.at("/accessToken").asText());
	}

	private ResultActions asShopper(MockHttpServletRequestBuilder request, Shopper shopper, Object body)
			throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + shopper.token());
		return pub(request, freshIp(), body);
	}

	private JsonNode placeOrder(Shop shop, Product product, String email) throws Exception {
		ObjectNode body = mapper.createObjectNode();
		body.put("name", "Sara Trabelsi");
		body.put("email", email);
		body.put("phone", "+216 20 123 456");
		body.put("address", "12 Rue de Marseille");
		body.put("city", "Tunis");
		body.put("postalCode", "1001");
		body.put("payment", "Cash on delivery");
		body.put("delivery", "standard");
		body.put("acceptTerms", true);
		body.putArray("lines").addObject().put("productId", product.id()).put("quantity", 1).putObject("selections");
		return json(mockMvc.perform(post(shop.pub() + "/orders").header("X-Forwarded-For", freshIp())
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isCreated()).andReturn()).at("/data");
	}

	private Account adminAccount() throws Exception {
		Account user = registerAndLogin();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(user.id()))),
				new Update().set("role", Role.ADMIN.name()), UserDocument.class);
		return new Account(user.id(), user.email(), login(user.email(), PASSWORD));
	}

	private JsonNode claims(String jwt) throws Exception {
		return mapper.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
	}

	private String tokenFromLink(String link) {
		return link.substring(link.indexOf("token=") + "token=".length());
	}

	// ------------------------------------------------------------------ U: token audiences

	@Test
	void shopperAndPlatformTokensAreNeverInterchangeable() throws Exception {
		Shop shop = shop();
		Shop other = shop();
		Shopper sara = register(shop);

		// the shopper token works for its own store ...
		asShopper(get(shop.pub() + "/account/me"), sara, null).andExpect(status().isOk());
		// ... not for another store (audience shopper:{storeId}) ...
		asShopper(get(other.pub() + "/account/me"), sara, null).andExpect(status().isUnauthorized());
		// ... and never on platform or super-admin routes
		mockMvc.perform(get(shop.admin() + "/products").header(HttpHeaders.AUTHORIZATION, "Bearer " + sara.token()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + sara.token()))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/admin/metrics").header(HttpHeaders.AUTHORIZATION, "Bearer " + sara.token()))
				.andExpect(status().isUnauthorized());

		// the other way round: a platform token (even the store owner's) is not a shopper session
		mockMvc.perform(get(shop.pub() + "/account/me").header("X-Forwarded-For", freshIp())
				.header(HttpHeaders.AUTHORIZATION, bearer(shop.owner()))).andExpect(status().isUnauthorized());
		mockMvc.perform(get(shop.pub() + "/account/me").header("X-Forwarded-For", freshIp()))
				.andExpect(status().isUnauthorized());

		// an ordinary platform user is refused by the admin API
		send(get("/api/v1/admin/metrics"), shop.owner(), null).andExpect(status().isForbidden());
		// the refresh cookie is its own and scoped to the shopper path
		MvcResult login = pub(post(shop.pub() + "/account/login"), freshIp(), Map.of("email", sara.email(),
				"password", PASSWORD)).andExpect(status().isOk()).andReturn();
		String cookie = login.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		assertThat(cookie).startsWith("sf_refresh=").contains("HttpOnly").contains("SameSite=Strict");
		assertThat(claims(sara.token()).at("/aud/0").asText()).isEqualTo("shopper:" + shop.id());
	}

	@Test
	void shopperLockoutAndRateLimits() throws Exception {
		Shop shop = shop();
		Shopper sara = register(shop);
		// five wrong passwords from five addresses (so the rate limit stays out of the way) lock the account
		for (int i = 0; i < 5; i++) {
			pub(post(shop.pub() + "/account/login"), freshIp(), Map.of("email", sara.email(), "password",
					"Wrong-pass1!")).andExpect(status().isUnauthorized());
		}
		pub(post(shop.pub() + "/account/login"), freshIp(), Map.of("email", sara.email(), "password", PASSWORD))
				.andExpect(status().isLocked());

		// one address hammering one login gets 429 on the sixth try
		Shopper tom = register(shop);
		String ip = freshIp();
		for (int i = 0; i < 5; i++) {
			pub(post(shop.pub() + "/account/login"), ip, Map.of("email", tom.email(), "password", PASSWORD))
					.andExpect(status().isOk());
		}
		pub(post(shop.pub() + "/account/login"), ip, Map.of("email", tom.email(), "password", PASSWORD))
				.andExpect(status().isTooManyRequests());

		// the contact form: 3 per 10 minutes per address
		String contactIp = freshIp();
		for (int i = 0; i < 3; i++) {
			pub(post(shop.pub() + "/contact"), contactIp, Map.of("name", "A", "email", "a@example.com", "message",
					"Hello there, is this in stock?")).andExpect(status().isAccepted());
		}
		pub(post(shop.pub() + "/contact"), contactIp, Map.of("name", "A", "email", "a@example.com", "message",
				"Hello there, is this in stock?")).andExpect(status().isTooManyRequests());
	}

	// ------------------------------------------------------------------ T: cart, wishlist, guest orders

	@Test
	void cartAndWishlistMergeAfterLogin() throws Exception {
		Shop shop = shop();
		Product a = product(shop, "Rose water " + UUID.randomUUID().toString().substring(0, 5), 10);
		Product b = product(shop, "Oud oil " + UUID.randomUUID().toString().substring(0, 5), 10);
		Shopper sara = register(shop);

		// an anonymous cart is reachable with its token only
		MvcResult created = pub(post(shop.pub() + "/cart"), freshIp(), null).andExpect(status().isCreated())
				.andReturn();
		String token = created.getResponse().getHeader("X-Cart-Token");
		assertThat(token).isNotBlank();
		pub(post(shop.pub() + "/cart/lines").header("X-Cart-Token", token), freshIp(), Map.of("productId", a.id(),
				"quantity", 2, "selections", Map.of())).andExpect(status().isOk());
		pub(get(shop.pub() + "/cart"), freshIp(), null).andExpect(status().is4xxClientError());

		// the signed-in shopper already had product b in a server cart
		asShopper(post(shop.pub() + "/cart/lines"), sara, Map.of("productId", b.id(), "quantity", 1, "selections",
				Map.of())).andExpect(status().isOk());
		JsonNode merged = data(asShopper(post(shop.pub() + "/cart/merge").header("X-Cart-Token", token), sara, null)
				.andExpect(status().isOk()));
		assertThat(merged.at("/lines")).hasSize(2);
		int quantity = 0;
		for (JsonNode line : merged.at("/lines")) {
			quantity += line.at("/quantity").asInt();
		}
		assertThat(quantity).isEqualTo(3);
		// merging again does not double the lines (the anonymous cart is gone)
		JsonNode again = data(asShopper(post(shop.pub() + "/cart/merge").header("X-Cart-Token", token), sara, null));
		int total = 0;
		for (JsonNode line : again.at("/lines")) {
			total += line.at("/quantity").asInt();
		}
		assertThat(total).isEqualTo(3);

		// wishlist: guest adds a, the account holds b; the merge is the union
		MvcResult wish = pub(put(shop.pub() + "/wishlist/" + a.id()), freshIp(), null).andExpect(status().isOk())
				.andReturn();
		String wishToken = wish.getResponse().getHeader("X-Wishlist-Token");
		assertThat(wishToken).isNotBlank();
		asShopper(put(shop.pub() + "/wishlist/" + b.id()), sara, null).andExpect(status().isOk());
		JsonNode wishlist = data(asShopper(post(shop.pub() + "/wishlist/merge").header("X-Wishlist-Token",
				wishToken), sara, Map.of("productIds", List.of(a.id()))).andExpect(status().isOk()));
		assertThat(wishlist.at("/productIds")).hasSize(2);
		asShopper(delete(shop.pub() + "/wishlist/" + a.id()), sara, null).andExpect(status().isOk());
		assertThat(data(asShopper(get(shop.pub() + "/wishlist"), sara, null)).at("/productIds")).hasSize(1);
	}

	@Test
	void guestOrdersAreLinkedToTheAccountByEmail() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Amber " + UUID.randomUUID().toString().substring(0, 5), 10);
		String email = "guest-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		JsonNode guest = placeOrder(shop, p, email);
		Shopper sara = register(shop, email);
		JsonNode orders = data(asShopper(get(shop.pub() + "/account/orders"), sara, null).andExpect(status()
				.isOk()));
		assertThat(orders.toString()).contains(guest.at("/number").asText());
		asShopper(get(shop.pub() + "/account/orders/{n}", guest.at("/number").asText()), sara, null)
				.andExpect(status().isOk());
		// someone else's shopper cannot read it
		Shopper other = register(shop);
		asShopper(get(shop.pub() + "/account/orders/{n}", guest.at("/number").asText()), other, null)
				.andExpect(status().isNotFound());
	}

	// ------------------------------------------------------------------ newsletter, contact, reviews, alerts

	@Test
	void newsletterNeedsDoubleOptIn() throws Exception {
		Shop shop = shop();
		String email = "news-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		pub(post(shop.pub() + "/newsletter"), freshIp(), Map.of("email", email, "source", "footer"))
				.andExpect(status().isOk());
		// not subscribed until the link in the mail is followed; asking again changes nothing visible
		pub(post(shop.pub() + "/newsletter"), freshIp(), Map.of("email", email, "source", "footer"))
				.andExpect(status().isOk());
		JsonNode before = data(send(get(shop.admin() + "/newsletter/subscribers"), shop.owner(), null));
		assertThat(before.at("/items/0/status").asText()).isEqualTo("pending");
		String link = mail.latest(email, "newsletter-confirmation").orElseThrow().link();
		String token = tokenFromLink(link);

		pub(get(shop.pub() + "/newsletter/confirm").param("token", "garbage"), freshIp(), null)
				.andExpect(status().is4xxClientError());
		pub(get(shop.pub() + "/newsletter/confirm").param("token", token), freshIp(), null)
				.andExpect(status().isOk());
		JsonNode after = data(send(get(shop.admin() + "/newsletter/subscribers"), shop.owner(), null));
		assertThat(after.at("/items/0/status").asText()).isEqualTo("confirmed");
		// the export lists confirmed subscribers only, with the header the mailing tools expect
		String exported = send(get(shop.admin() + "/newsletter/subscribers/export"), shop.owner(), null)
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(exported).startsWith("email,source,confirmedAt\n").contains(email + ",footer,");
		// a confirm token is not an unsubscribe token
		pub(get(shop.pub() + "/newsletter/unsubscribe").param("token", token), freshIp(), null)
				.andExpect(status().is4xxClientError());
		// only members read the list
		Account stranger = registerAndLogin();
		send(get(shop.admin() + "/newsletter/subscribers"), stranger, null).andExpect(status().isNotFound());
	}

	@Test
	void honeypotMessagesAreDroppedSilently() throws Exception {
		Shop shop = shop();
		pub(post(shop.pub() + "/contact"), freshIp(), Map.of("name", "Bot", "email", "bot@example.com", "message",
				"Buy cheap watches now, click here", "honeypot", "http://spam.example")).andExpect(status()
						.isAccepted());
		pub(post(shop.pub() + "/contact"), freshIp(), Map.of("name", "Sara", "email", "sara@example.com",
				"message", "Do you ship to Sfax?")).andExpect(status().isAccepted());
		JsonNode inbox = data(send(get(shop.admin() + "/contact-messages"), shop.owner(), null));
		assertThat(inbox.at("/items")).hasSize(1);
		assertThat(inbox.at("/items/0/email").asText()).isEqualTo("sara@example.com");
		pub(post(shop.pub() + "/contact"), freshIp(), Map.of("name", "", "email", "nope", "message", "x"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void reviewsWaitForModeration() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Neroli " + UUID.randomUUID().toString().substring(0, 5), 10);
		String email = "buyer-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		placeOrder(shop, p, email);
		Shopper buyer = register(shop, email);

		JsonNode submitted = data(asShopper(post(shop.pub() + "/products/" + p.slug() + "/reviews"), buyer,
				Map.of("name", "Sara", "rating", 5, "title", "Lovely", "body",
						"Smells wonderful and lasts all day long."))
				.andExpect(status().isCreated()));
		assertThat(submitted.at("/status").asText()).isEqualTo("pending");
		assertThat(submitted.at("/verifiedPurchase").asBoolean()).isTrue();
		// a second review by the same shopper for the same product is refused
		asShopper(post(shop.pub() + "/products/" + p.slug() + "/reviews"), buyer, Map.of("name", "Sara", "rating",
				4, "title", "Again", "body", "Trying to post again here.")).andExpect(status().isConflict());
		// out-of-range rating
		pub(post(shop.pub() + "/products/" + p.slug() + "/reviews"), freshIp(), Map.of("name", "Bob", "rating", 9,
				"title", "x", "body", "Far too enthusiastic review"))
				.andExpect(status().isBadRequest());

		// nothing is public yet
		assertThat(data(pub(get(shop.pub() + "/products/" + p.slug() + "/reviews"), freshIp(), null))
				.at("/items")).isEmpty();
		assertThat(data(pub(get(shop.pub() + "/testimonials"), freshIp(), null))).isEmpty();
		JsonNode queue = data(send(get(shop.admin() + "/reviews").param("status", "pending"), shop.owner(), null));
		assertThat(queue.at("/items")).hasSize(1);
		assertThat(data(send(get(shop.admin() + "/inbox/summary"), shop.owner(), null)).toString())
				.contains("pending");

		String id = queue.at("/items/0/id").asText();
		send(patch(shop.admin() + "/reviews/" + id), shop.owner(), Map.of("status", "approved"))
				.andExpect(status().isOk());
		JsonNode list = data(pub(get(shop.pub() + "/products/" + p.slug() + "/reviews"), freshIp(), null));
		assertThat(list.at("/items")).hasSize(1);
		assertThat(list.at("/histogram/count").asInt()).isEqualTo(1);
		assertThat(list.at("/histogram/average").asDouble()).isEqualTo(5.0);
		assertThat(data(pub(get(shop.pub() + "/testimonials"), freshIp(), null))).hasSize(1);

		send(patch(shop.admin() + "/reviews/" + id), shop.owner(), Map.of("status", "rejected"))
				.andExpect(status().isOk());
		assertThat(data(pub(get(shop.pub() + "/products/" + p.slug() + "/reviews"), freshIp(), null))
				.at("/items")).isEmpty();
		// strangers cannot moderate
		send(patch(shop.admin() + "/reviews/" + id), registerAndLogin(), Map.of("status", "approved"))
				.andExpect(status().isNotFound());
	}

	@Test
	void stockAlertsAreSentOnceWhenTheProductIsBack() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Musk " + UUID.randomUUID().toString().substring(0, 5), 0);
		String email = "wait-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		JsonNode first = data(pub(post(shop.pub() + "/products/" + p.slug() + "/stock-alerts"), freshIp(),
				Map.of("email", email)).andExpect(status().isOk()));
		assertThat(first.at("/subscribed").asBoolean()).isTrue();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(p.id()))), new Update().set("stock", 4),
				"products");
		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(mail.latest(email, "stock-alert"))
				.isPresent());
		// back in stock: no new subscription is needed or taken
		JsonNode second = data(pub(post(shop.pub() + "/products/" + p.slug() + "/stock-alerts"), freshIp(),
				Map.of("email", "other@example.com")).andExpect(status().isOk()));
		assertThat(second.at("/inStock").asBoolean()).isTrue();
	}

	@Test
	void shareLinksAreStablePerProductAndOnlyForLiveProducts() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Share " + UUID.randomUUID().toString().substring(0, 5), 3);
		JsonNode first = data(pub(post(shop.pub() + "/products/" + p.slug() + "/share"), freshIp(), null)
				.andExpect(status().isOk()));
		JsonNode again = data(pub(post(shop.pub() + "/products/" + p.slug() + "/share"), freshIp(), null)
				.andExpect(status().isOk()));
		assertThat(first.at("/code").asText()).hasSize(8).isEqualTo(again.at("/code").asText());
		assertThat(first.at("/url").asText()).endsWith("/site/" + shop.id() + "/s/" + first.at("/code").asText());
		JsonNode target = data(pub(get(shop.pub() + "/share/" + first.at("/code").asText()), freshIp(), null)
				.andExpect(status().isOk()));
		assertThat(target.at("/path").asText()).isEqualTo("products/" + p.slug());
		// unknown code, another store's code and a hidden product all look the same
		pub(get(shop.pub() + "/share/zzzzzzzz"), freshIp(), null).andExpect(status().isNotFound());
		Shop other = shop();
		pub(get(other.pub() + "/share/" + first.at("/code").asText()), freshIp(), null)
				.andExpect(status().isNotFound());
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(p.id()))), new Update().set("status",
				"draft"), "products");
		pub(get(shop.pub() + "/share/" + first.at("/code").asText()), freshIp(), null)
				.andExpect(status().isNotFound());
		pub(post(shop.pub() + "/products/" + p.slug() + "/share"), freshIp(), null).andExpect(status().isNotFound());
	}

	@Test
	void aVeryBusyDayKeepsItsExactCountAndTheRangeStaysCorrect() throws Exception {
		Shop shop = shop();
		LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(3);
		Instant at = day.atTime(10, 0).toInstant(ZoneOffset.UTC);
		for (int i = 0; i < 5; i++) {
			event(shop, "busy-session-" + i, "page_view", "/", null, at.plusSeconds(i), "desktop", null);
		}
		try {
			rollup.setKeyCap(2);
			AnalyticsDailyDocument doc = rollup.compute(shop.id(), day);
			assertThat(doc.getVisitors()).isEqualTo(5);
			assertThat(doc.getVisitorKeys()).hasSize(2);
			// the same visitors on a second (uncapped) day are not counted twice: 5 exact on day 1, the 2 kept keys overlap
			rollup.setKeyCap(50_000);
			AnalyticsDailyDocument whole = rollup.compute(shop.id(), day);
			assertThat(com.attia.advanced_auth_api.analytics.AnalyticsService.uniqueVisitors(List.of(doc, whole)))
					.isBetween(5L, 8L);
			assertThat(com.attia.advanced_auth_api.analytics.AnalyticsService.uniqueVisitors(List.of(whole)))
					.isEqualTo(5);
		} finally {
			rollup.setKeyCap(50_000);
		}
	}

	@Test
	void credentialsAreAllowedOnlyWhereARefreshCookieIsUsed() throws Exception {
		String origin = "http://localhost:8081";
		for (String path : List.of("/api/v1/auth/refresh", "/api/v1/public/stores/abc/account/login",
				"/api/v1/public/stores/abc/account/refresh")) {
			mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options(path)
					.header("Origin", origin).header("Access-Control-Request-Method", "POST"))
					.andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result
							.MockMvcResultMatchers.header().string("Access-Control-Allow-Credentials", "true"));
		}
		for (String path : List.of("/api/v1/public/stores/abc/orders", "/api/v1/public/stores/abc/newsletter",
				"/api/v1/stores", "/api/v1/admin/users", "/api/v1/stores/abc/products")) {
			mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options(path)
					.header("Origin", origin).header("Access-Control-Request-Method", "POST"))
					.andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result
							.MockMvcResultMatchers.header().doesNotExist("Access-Control-Allow-Credentials"));
		}
	}

	// ------------------------------------------------------------------ T-60 and the rollup

	@Test
	void eventBeaconValidationDoNotTrackAndRollupMaths() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Cedar " + UUID.randomUUID().toString().substring(0, 5), 5);
		String ua = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit Mobile Safari";

		Map<String, Object> good = Map.of("sessionId", "sess-aaaaaaaa", "referrer",
				"https://www.google.com/search?q=x", "events", List.of(Map.of("type", "page_view", "path", "/"),
						Map.of("type", "product_view", "path", "/p/x", "productId", p.id())));
		pub(post(shop.pub() + "/events").header(HttpHeaders.USER_AGENT, ua), freshIp(), good)
				.andExpect(status().isNoContent());
		assertThat(count(shop)).isEqualTo(2);

		// validation: unknown type, bad session id, bad product id, bad path, too many events
		pub(post(shop.pub() + "/events"), freshIp(), Map.of("sessionId", "sess-aaaaaaaa", "events", List.of(Map.of(
				"type", "hack")))).andExpect(status().isBadRequest());
		pub(post(shop.pub() + "/events"), freshIp(), Map.of("sessionId", "short", "events", List.of(Map.of("type",
				"page_view")))).andExpect(status().isBadRequest());
		pub(post(shop.pub() + "/events"), freshIp(), Map.of("sessionId", "sess-aaaaaaaa", "events", List.of(Map.of(
				"type", "product_view", "productId", "not-an-id")))).andExpect(status().isBadRequest());
		pub(post(shop.pub() + "/events"), freshIp(), Map.of("sessionId", "sess-aaaaaaaa", "events", List.of(Map.of(
				"type", "page_view", "path", "no-slash")))).andExpect(status().isBadRequest());
		List<Map<String, Object>> many = new ArrayList<>();
		for (int i = 0; i < 51; i++) {
			many.add(Map.of("type", "page_view", "path", "/"));
		}
		pub(post(shop.pub() + "/events"), freshIp(), Map.of("sessionId", "sess-aaaaaaaa", "events", many))
				.andExpect(status().isBadRequest());
		// a refused batch stores nothing, not even its valid part
		assertThat(count(shop)).isEqualTo(2);

		// Do Not Track and Global Privacy Control: 204 and nothing stored
		pub(post(shop.pub() + "/events").header("DNT", "1"), freshIp(), good).andExpect(status().isNoContent());
		pub(post(shop.pub() + "/events").header("Sec-GPC", "1"), freshIp(), good).andExpect(status()
				.isNoContent());
		// bots are dropped
		pub(post(shop.pub() + "/events").header(HttpHeaders.USER_AGENT, "Googlebot/2.1"), freshIp(), good)
				.andExpect(status().isNoContent());
		assertThat(count(shop)).isEqualTo(2);

		// rollup maths on a past day: visitor A has 4 events in two visits (gap above 30 minutes), B has one
		LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(2);
		Instant noon = day.atTime(12, 0).toInstant(ZoneOffset.UTC);
		event(shop, "visitorA-0001", "page_view", "/", null, noon, "mobile", "news.example");
		event(shop, "visitorA-0001", "product_view", "/p/x", p.id(), noon.plusSeconds(600), "mobile", null);
		event(shop, "visitorA-0001", "add_to_cart", "/p/x", p.id(), noon.plusSeconds(1200), "mobile", null);
		event(shop, "visitorA-0001", "page_view", "/cart", null, noon.plusSeconds(4000), "mobile", null);
		event(shop, "visitorB-0002", "page_view", "/", null, noon.plusSeconds(60), "desktop", "news.example");
		AnalyticsDailyDocument computed = rollup.rollupDay(shop.id(), day);
		assertThat(computed.getVisitors()).isEqualTo(2);
		assertThat(computed.getSessions()).isEqualTo(3);
		assertThat(computed.getPageViews()).isEqualTo(3);
		assertThat(computed.getProductViewers()).isEqualTo(1);
		assertThat(computed.getCartAdders()).isEqualTo(1);
		assertThat(computed.getCheckoutStarters()).isZero();
		assertThat(computed.getTopPages().get(0).getPath()).isEqualTo("/");
		assertThat(computed.getTopPages().get(0).getViews()).isEqualTo(2);
		assertThat(computed.getTopReferrers().get(0).getReferrer()).isEqualTo("news.example");
		assertThat(computed.getTopReferrers().get(0).getVisits()).isEqualTo(2);
		assertThat(computed.getDevices()).containsEntry("mobile", 1L).containsEntry("desktop", 1L);
		// running the job again changes nothing (it recomputes, it does not add)
		rollup.rollupDay(shop.id(), day);
		assertThat(mongo.count(Query.query(Criteria.where("storeId").is(shop.id()).and("date").is(day.toString())),
				AnalyticsDailyDocument.class)).isEqualTo(1);

		// K-07 .. K-09 now read the rollups: no simulated flag
		JsonNode overview = data(send(get(shop.admin() + "/analytics/overview").param("range", "7d"), shop.owner(), null));
		assertThat(overview.at("/visitorsSimulated").asBoolean()).isFalse();
		assertThat(overview.at("/kpis/visitors").asInt()).isGreaterThanOrEqualTo(2);
		JsonNode traffic = data(send(get(shop.admin() + "/analytics/traffic").param("range", "7d"), shop.owner(),
				null));
		assertThat(traffic.at("/simulated").asBoolean()).isFalse();
		assertThat(traffic.at("/visitors").asInt()).isGreaterThanOrEqualTo(2);
		JsonNode funnel = data(send(get(shop.admin() + "/analytics/conversion-funnel").param("range", "7d"), shop.owner(),
				null));
		assertThat(funnel.at("/simulated").asBoolean()).isFalse();
		// a store with no events shows zeros, and another store's events never leak in
		Shop empty = shop();
		JsonNode none = data(send(get(empty.admin() + "/analytics/traffic").param("range", "7d"), empty.owner(),
				null));
		assertThat(none.at("/visitors").asInt()).isZero();
	}

	private long count(Shop shop) {
		return mongo.count(Query.query(Criteria.where("storeId").is(shop.id())), AnalyticsEventDocument.class);
	}

	private void event(Shop shop, String session, String type, String path, String productId, Instant at,
			String device, String referrer) {
		mongo.insert(AnalyticsEventDocument.builder().storeId(shop.id()).sessionId(session).type(type).path(path)
				.productId(productId).device(device).referrer(referrer).at(at).build());
	}

	// ------------------------------------------------------------------ V: super-admin

	@Test
	void adminApiIsForAdminsAndEveryCallIsAudited() throws Exception {
		Shop shop = shop();
		Account admin = adminAccount();
		JsonNode metrics = data(send(get("/api/v1/admin/metrics"), admin, null).andExpect(status().isOk()));
		assertThat(metrics.at("/users").asInt()).isGreaterThan(0);
		assertThat(metrics.at("/signupsPerDay")).hasSize(30);
		JsonNode users = data(send(get("/api/v1/admin/users").param("q", shop.owner().email()), admin, null));
		assertThat(users.at("/items")).hasSize(1);
		assertThat(data(send(get("/api/v1/admin/stores"), admin, null)).at("/total").asInt()).isGreaterThan(0);
		assertThat(data(send(get("/api/v1/admin/stores/" + shop.id()), admin, null)).at("/store/ownerEmail")
				.asText()).isEqualTo(shop.owner().email());
		send(get("/api/v1/admin/jobs"), admin, null).andExpect(status().isOk());
		send(get("/api/v1/admin/domains"), admin, null).andExpect(status().isOk());
		send(get("/api/v1/admin/audit-log"), admin, null).andExpect(status().isOk());

		// every request an administrator makes is on the audit log
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(mongo.count(Query.query(Criteria
				.where("userId").is(admin.id()).and("action").is(AuditAction.ADMIN_REQUEST)),
				AuditLogDocument.class)).isGreaterThanOrEqualTo(6));

		// no self-demotion, no self-disable
		send(patch("/api/v1/admin/users/" + admin.id()), admin, Map.of("role", "USER")).andExpect(status()
				.isConflict());
		send(patch("/api/v1/admin/users/" + admin.id()), admin, Map.of("enabled", false)).andExpect(status()
				.isConflict());
		// disabling the store owner closes the login
		send(patch("/api/v1/admin/users/" + shop.owner().id()), admin, Map.of("enabled", false))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/v1/auth/login").header("X-Forwarded-For", freshIp()).contentType(MediaType
				.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("email", shop.owner().email(),
						"password", PASSWORD)))).andExpect(status().is4xxClientError());
		send(patch("/api/v1/admin/users/" + shop.owner().id()), admin, Map.of("enabled", true))
				.andExpect(status().isOk());
	}

	@Test
	void suspendingAStoreBlocksItsStorefront() throws Exception {
		Shop shop = shop();
		Account admin = adminAccount();
		pub(get(shop.pub() + "/config"), freshIp(), null).andExpect(status().isOk());
		send(post("/api/v1/admin/stores/" + shop.id() + "/suspend"), admin, Map.of("reason", "Chargebacks"))
				.andExpect(status().isOk());
		pub(get(shop.pub() + "/config"), freshIp(), null).andExpect(status().is4xxClientError());
		send(post("/api/v1/admin/stores/" + shop.id() + "/suspend"), admin, Map.of("reason", "again"))
				.andExpect(status().isConflict());
		send(post("/api/v1/admin/stores/" + shop.id() + "/unsuspend"), admin, null).andExpect(status().isOk());
		pub(get(shop.pub() + "/config"), freshIp(), null).andExpect(status().isOk());
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(mongo.count(Query.query(Criteria
				.where("storeId").is(shop.id()).and("action").is(AuditAction.ADMIN_STORE_SUSPENDED)),
				AuditLogDocument.class)).isEqualTo(1));
	}

	@Test
	void impersonationIsAuditedScopedAndExpiresInFifteenMinutes() throws Exception {
		Shop shop = shop();
		Shop other = shop();
		Account admin = adminAccount();
		// only administrators may start one
		send(post("/api/v1/admin/stores/" + shop.id() + "/impersonate"), shop.owner(), null)
				.andExpect(status().isForbidden());
		assertThat(mongo.count(Query.query(Criteria.where("storeId").is(shop.id()).and("action").is(
				AuditAction.ADMIN_IMPERSONATION_STARTED)), AuditLogDocument.class)).isZero();

		JsonNode started = data(send(post("/api/v1/admin/stores/" + shop.id() + "/impersonate"), admin, null)
				.andExpect(status().isOk()));
		String token = started.at("/accessToken").asText();
		assertThat(started.at("/impersonating").asBoolean()).isTrue();
		assertThat(started.at("/storeId").asText()).isEqualTo(shop.id());
		JsonNode claims = claims(token);
		assertThat(claims.at("/exp").asLong() - claims.at("/iat").asLong()).isEqualTo(15 * 60L);
		assertThat(claims.at("/imp").asText()).isEqualTo(admin.id());
		// the audit row exists straight away, names the admin and the store
		AuditLogDocument row = mongo.findOne(Query.query(Criteria.where("storeId").is(shop.id()).and("action").is(
				AuditAction.ADMIN_IMPERSONATION_STARTED)), AuditLogDocument.class);
		assertThat(row).isNotNull();
		assertThat(row.getUserId()).isEqualTo(admin.id());
		assertThat(row.getActorType()).isEqualTo("admin");

		String auth = "Bearer " + token;
		// it works inside the store ...
		mockMvc.perform(get(shop.admin() + "/products").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isOk());
		// ... and nowhere else: other stores, team, security, credentials, the admin API, the store itself
		mockMvc.perform(get(other.admin() + "/products").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get(shop.admin() + "/team").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get(shop.admin() + "/security/2fa").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(delete(shop.admin()).header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/admin/metrics").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/account/export").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void referenceOverridesChangeTheServedListAndItsEtag() throws Exception {
		Account admin = adminAccount();
		MvcResult before = mockMvc.perform(get("/api/v1/reference/registrars")).andExpect(status().isOk())
				.andReturn();
		String etag = before.getResponse().getHeader(HttpHeaders.ETAG);
		String id = "TestRegistrar" + UUID.randomUUID().toString().substring(0, 5);
		send(put("/api/v1/admin/reference/registrars/" + id), admin, Map.of("value", Map.of("name", id,
				"autoConnect", false, "dnsHelpUrl", "https://example.com/help"))).andExpect(status().isOk());
		MvcResult after = mockMvc.perform(get("/api/v1/reference/registrars")).andExpect(status().isOk())
				.andReturn();
		assertThat(after.getResponse().getHeader(HttpHeaders.ETAG)).isNotEqualTo(etag);
		assertThat(after.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains(id);
		send(put("/api/v1/admin/reference/countries/FR"), admin, Map.of("value", Map.of("name", "x")))
				.andExpect(status().isNotFound());
		send(delete("/api/v1/admin/reference/registrars/" + id), admin, null).andExpect(status().isNoContent());
		assertThat(mockMvc.perform(get("/api/v1/reference/registrars")).andReturn().getResponse().getHeader(
				HttpHeaders.ETAG)).isEqualTo(etag);
	}

	// ------------------------------------------------------------------ R: webhooks

	@Test
	void outboundWebhooksAreSignedAndRetriedWithBackoff() throws Exception {
		Shop shop = shop();
		List<Map<String, String>> received = new CopyOnWriteArrayList<>();
		AtomicInteger calls = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/hook", exchange -> {
			byte[] body = exchange.getRequestBody().readAllBytes();
			received.add(Map.of("body", new String(body, StandardCharsets.UTF_8), "sig", exchange.getRequestHeaders()
					.getFirst("X-Signature"), "ts", exchange.getRequestHeaders().getFirst("X-Webhook-Timestamp"),
					"event", exchange.getRequestHeaders().getFirst("X-Webhook-Event")));
			int status = calls.incrementAndGet() == 1 ? 500 : 200;
			exchange.sendResponseHeaders(status, -1);
			exchange.close();
		});
		server.start();
		try {
			String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
			JsonNode created = data(send(post(shop.admin() + "/integrations/webhooks"), shop.owner(), Map.of("url",
					url, "events", List.of("product.created"))).andExpect(status().isCreated()));
			String secret = created.at("/secret").asText();
			String endpointId = created.at("/endpoint/id").asText();
			assertThat(secret).startsWith("whsec_");
			// the secret is shown once: listing never returns it
			assertThat(data(send(get(shop.admin() + "/integrations"), shop.owner(), null)).toString())
					.doesNotContain(secret);

			product(shop, "Hooked " + UUID.randomUUID().toString().substring(0, 5), 3);
			await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(received.size())
					.isGreaterThanOrEqualTo(2));
			Map<String, String> last = received.get(received.size() - 1);
			assertThat(last.get("event")).isEqualTo("product.created");
			// the signature covers "timestamp.body" and verifies with the secret
			assertThat(last.get("sig")).isEqualTo(WebhookSigner.sign(secret, Long.parseLong(last.get("ts")), last
					.get("body")));
			assertThat(WebhookSigner.sign("whsec_other", Long.parseLong(last.get("ts")), last.get("body")))
					.isNotEqualTo(last.get("sig"));
			assertThat(received.get(0).get("body")).isEqualTo(last.get("body"));
			await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
				JsonNode deliveries = data(send(get(shop.admin() + "/integrations/webhooks/" + endpointId
						+ "/deliveries"), shop.owner(), null));
				assertThat(deliveries.at("/items/0/state").asText()).isEqualTo("succeeded");
				assertThat(deliveries.at("/items/0/attempts").asInt()).isEqualTo(2);
			});
			// strangers cannot add endpoints
			send(post(shop.admin() + "/integrations/webhooks"), registerAndLogin(), Map.of("url", url, "events",
					List.of("*"))).andExpect(status().isNotFound());
			send(delete(shop.admin() + "/integrations/webhooks/" + endpointId), shop.owner(), null)
					.andExpect(status().isNoContent());
		} finally {
			server.stop(0);
		}
	}

	@Test
	void inboundWebhooksAreSignedAndIdempotent() throws Exception {
		Shop shop = shop();
		String email = "bounce-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		pub(post(shop.pub() + "/newsletter"), freshIp(), Map.of("email", email)).andExpect(status().isOk());
		String payload = "{\"id\":\"evt_" + UUID.randomUUID() + "\",\"event\":\"bounce\",\"email\":\"" + email
				+ "\"}";
		String good = WebhookSigner.signBody("inbound-mail-secret", payload.getBytes(StandardCharsets.UTF_8));

		// no secret configured for this provider: the route does not exist
		mockMvc.perform(post("/api/v1/webhooks/mail/unconfigured").contentType(MediaType.APPLICATION_JSON)
				.header("X-Signature", good).content(payload)).andExpect(status().isNotFound());
		// missing or wrong signature, and a signature of another body
		mockMvc.perform(post("/api/v1/webhooks/mail/inbound-test".replace("inbound-test", "mail"))
				.contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/v1/webhooks/mail/mail").contentType(MediaType.APPLICATION_JSON)
				.header("X-Signature", WebhookSigner.signBody("inbound-mail-secret", "{}".getBytes(
						StandardCharsets.UTF_8))).content(payload)).andExpect(status().isUnauthorized());
		assertThat(data(send(get(shop.admin() + "/newsletter/subscribers"), shop.owner(), null)).at("/items/0/status")
				.asText()).isEqualTo("pending");

		mockMvc.perform(post("/api/v1/webhooks/mail/mail").contentType(MediaType.APPLICATION_JSON)
				.header("X-Signature", good).content(payload)).andExpect(status().isOk());
		assertThat(data(send(get(shop.admin() + "/newsletter/subscribers"), shop.owner(), null)).at("/items/0/status")
				.asText()).isEqualTo("bounced");
		// the same event id again is acknowledged and not applied twice
		JsonNode again = json(mockMvc.perform(post("/api/v1/webhooks/mail/mail").contentType(MediaType
				.APPLICATION_JSON).header("X-Signature", good).content(payload)).andExpect(status().isOk())
				.andReturn()).at("/data");
		assertThat(again.at("/applied").asBoolean()).isFalse();
	}

	// ------------------------------------------------------------------ GDPR

	@Test
	void erasingAShopperAnonymisesPersonalDataButKeepsOrderTotals() throws Exception {
		Shop shop = shop();
		Product p = product(shop, "Lavender " + UUID.randomUUID().toString().substring(0, 5), 10);
		String email = "erase-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
		JsonNode order = placeOrder(shop, p, email);
		Shopper sara = register(shop, email);
		pub(post(shop.pub() + "/newsletter"), freshIp(), Map.of("email", email)).andExpect(status().isOk());
		asShopper(put(shop.pub() + "/wishlist/" + p.id()), sara, null).andExpect(status().isOk());

		JsonNode export = data(asShopper(get(shop.pub() + "/account/export"), sara, null).andExpect(status().isOk()));
		assertThat(export.toString()).contains(email).contains(order.at("/number").asText());

		// the password is required, a wrong one erases nothing
		asShopper(delete(shop.pub() + "/account/me"), sara, Map.of("password", "Wrong-pass1!"))
				.andExpect(status().is4xxClientError());
		asShopper(delete(shop.pub() + "/account/me"), sara, Map.of("password", PASSWORD))
				.andExpect(status().isNoContent());

		OrderDocument stored = mongo.findOne(Query.query(Criteria.where("storeId").is(shop.id()).and("number").is(
				order.at("/number").asText())), OrderDocument.class);
		assertThat(stored).isNotNull();
		assertThat(stored.getEmail()).isNotEqualTo(email);
		assertThat(stored.getCustomerName()).isEqualTo("Deleted customer");
		assertThat(stored.getPhone()).isNull();
		assertThat(stored.getTotal()).isEqualByComparingTo(new BigDecimal(order.at("/total").asText()));
		assertThat(mongo.count(Query.query(Criteria.where("storeId").is(shop.id()).and("email").is(email)),
				"newsletter_subscribers")).isZero();
		// the session is gone and the address cannot sign in any more
		asShopper(get(shop.pub() + "/account/me"), sara, null).andExpect(status().isUnauthorized());
		pub(post(shop.pub() + "/account/login"), freshIp(), Map.of("email", email, "password", PASSWORD))
				.andExpect(status().isUnauthorized());

		// B-07: the platform account export has no secrets in it
		JsonNode mine = data(send(get("/api/v1/account/export"), shop.owner(), null).andExpect(status().isOk()));
		assertThat(mine.at("/profile/email").asText()).isEqualTo(shop.owner().email());
		assertThat(mine.toString()).doesNotContain("passwordHash").doesNotContain("twoFactorSecret");
	}
}
