package com.attia.advanced_auth_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreMemberRepository;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Phase 3 contract: the public storefront API, checkout, the order desk, tenant isolation and the role matrix. */
class OrdersApiIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;
	@Autowired
	private StoreMemberRepository members;
	@Autowired
	private StoreRepository stores;

	private record Shop(Account owner, String id, String slug, String domain, List<String> categoryIds) {
		String pub() {
			return "/api/v1/public/stores/" + id;
		}

		String admin() {
			return "/api/v1/stores/" + id;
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
		String name = "shop" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ".com";
		domain.put("name", name);
		domain.put("mode", "bought-elsewhere");
		domain.put("registrar", "Cloudflare");
		body.set("design", mapper.valueToTree(presets.createDefaultDesign("perfume-beauty", "en", 4121)));
		body.put("productCount", 8);
		MvcResult created = mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isAccepted()).andReturn();
		String id = json(created).at("/data/store/id").asText();
		String slug = json(created).at("/data/store/slug").asText();
		// deterministic money rules: tax 10 %, shipping 8, free shipping from 100, pickup on, both payments
		StoreDocument store = stores.findById(id).orElseThrow();
		store.getSettings().setTaxRate(10);
		store.getSettings().setShippingFlatRate(8);
		store.getSettings().setFreeShippingOver(100);
		store.getSettings().setPickupEnabled(true);
		stores.save(store);
		MvcResult cats = mockMvc.perform(get("/api/v1/stores/" + id + "/categories")
				.header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isOk()).andReturn();
		List<String> ids = new ArrayList<>();
		json(cats).at("/data").forEach(c -> ids.add(c.get("id").asText()));
		return new Shop(owner, id, slug, name, ids);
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

	private static String unique(String prefix) {
		return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
	}

	private String createProduct(Shop shop, String title, String price, int stock, String... variantOptions)
			throws Exception {
		ObjectNode body = mapper.createObjectNode();
		body.put("title", title);
		body.put("description", "A fine product.");
		body.put("price", new java.math.BigDecimal(price));
		body.put("stock", stock);
		body.put("sku", unique("SKU-"));
		body.put("categoryId", shop.categoryIds().get(0));
		body.put("status", "active");
		body.putArray("tags").add("gift");
		if (variantOptions.length > 0) {
			ArrayNode options = body.putArray("variants").addObject().put("name", "Size").putArray("options");
			for (String o : variantOptions) {
				options.add(o);
			}
		}
		return json(send(post(shop.admin() + "/products"), shop.owner(), body).andExpect(status().isCreated())
				.andReturn()).at("/data/id").asText();
	}

	private String createCoupon(Shop shop, String code, String type, double value, double minimum, int usageLimit)
			throws Exception {
		ObjectNode body = mapper.createObjectNode().put("code", code).put("type", type).put("value", value)
				.put("minimum", minimum).put("usageLimit", usageLimit);
		return json(send(post(shop.admin() + "/discounts"), shop.owner(), body).andExpect(status().isCreated())
				.andReturn()).at("/data/id").asText();
	}

	private ObjectNode order(String email, String payment, String delivery, Object... lines) {
		ObjectNode body = mapper.createObjectNode();
		body.put("name", "Sara Trabelsi");
		body.put("email", email);
		body.put("phone", "+216 20 123 456");
		body.put("address", "12 Rue de Marseille");
		body.put("city", "Tunis");
		body.put("postalCode", "1001");
		body.put("payment", payment);
		body.put("delivery", delivery);
		body.put("acceptTerms", true);
		ArrayNode array = body.putArray("lines");
		for (int i = 0; i < lines.length; i += 2) {
			array.addObject().put("productId", (String) lines[i]).put("quantity", (Integer) lines[i + 1])
					.putObject("selections");
		}
		return body;
	}

	private ResultActions place(Shop shop, ObjectNode body, String key) throws Exception {
		return mockMvc.perform(post(shop.pub() + "/orders").header("X-Forwarded-For", freshIp())
				.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body)));
	}

	private JsonNode placeOk(Shop shop, ObjectNode body) throws Exception {
		return json(place(shop, body, UUID.randomUUID().toString()).andExpect(status().isCreated()).andReturn())
				.at("/data");
	}

	private int stockOf(Shop shop, String productId) throws Exception {
		return json(send(get(shop.admin() + "/products/" + productId), shop.owner(), null).andReturn())
				.at("/data/stock").asInt();
	}

	private JsonNode adminOrder(Shop shop, String idOrNumber) throws Exception {
		return json(send(get(shop.admin() + "/orders/" + idOrNumber), shop.owner(), null).andExpect(status().isOk())
				.andReturn()).at("/data");
	}

	private void moveTo(Shop shop, String orderId, String status, int expected) throws Exception {
		send(patch(shop.admin() + "/orders/" + orderId + "/status"), shop.owner(),
				mapper.createObjectNode().put("status", status)).andExpect(status().is(expected));
	}

	// ------------------------------------------------------------------ T-01 … T-19

	@Test
	void storefrontBootstrapCatalogueAndCaching() throws Exception {
		Shop shop = shop();
		String key = unique("Cashmere ");
		String cheap = createProduct(shop, key + " cheap", "10.00", 5, "S", "M");
		createProduct(shop, key + " dear", "99.50", 0);

		// T-01 by id, slug, domain and X-Store-Domain; an unknown key is a 404
		for (String k : List.of(shop.id(), shop.slug(), shop.domain(), "www." + shop.domain())) {
			mockMvc.perform(get("/api/v1/public/stores/" + k + "/config")).andExpect(status().isOk())
					.andExpect(jsonPath("$.data.id").value(shop.id()))
					.andExpect(jsonPath("$.data.identity.name").value(org.hamcrest.Matchers.startsWith("Atelier ")))
					.andExpect(jsonPath("$.data.settings.pickupEnabled").value(true))
					.andExpect(jsonPath("$.data.design.palette.primary").exists())
					.andExpect(jsonPath("$.data.nav.categories").isArray());
		}
		mockMvc.perform(get("/api/v1/public/stores/_/config").header("X-Store-Domain", shop.domain()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(shop.id()));
		mockMvc.perform(get("/api/v1/public/stores/nope-nope/config")).andExpect(status().isNotFound());

		// caching: Cache-Control, ETag, 304 on If-None-Match
		MvcResult first = mockMvc.perform(get(shop.pub() + "/categories")).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "public, max-age=60, stale-while-revalidate=300"))
				.andExpect(header().exists("ETag")).andReturn();
		String etag = first.getResponse().getHeader("ETag");
		mockMvc.perform(get(shop.pub() + "/categories").header("If-None-Match", etag))
				.andExpect(status().isNotModified());

		// T-12 filters, sort, facets
		JsonNode all = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key)
				.param("sort", "low")).andExpect(status().isOk()).andReturn()).at("/data");
		assertThat(all.at("/total").asInt()).isEqualTo(2);
		assertThat(all.at("/items/0/title").asText()).endsWith("cheap");
		assertThat(all.at("/items/0/stockState").asText()).isEqualTo("low");
		assertThat(all.at("/items/1/stockState").asText()).isEqualTo("out");
		assertThat(all.at("/facets/priceRange/min").decimalValue()).isEqualByComparingTo("10.00");
		assertThat(all.at("/facets/priceRange/max").decimalValue()).isEqualByComparingTo("99.50");
		assertThat(all.at("/facets/options/Size").toString()).contains("S").contains("M");
		JsonNode high = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key).param("sort", "high"))
				.andReturn()).at("/data");
		assertThat(high.at("/items/0/title").asText()).endsWith("dear");
		JsonNode inStock = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key)
				.param("inStock", "true")).andReturn()).at("/data");
		assertThat(inStock.at("/total").asInt()).isEqualTo(1);
		JsonNode priced = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key)
				.param("minPrice", "50")).andReturn()).at("/data");
		assertThat(priced.at("/total").asInt()).isEqualTo(1);
		JsonNode option = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key)
				.param("option[Size]", "M")).andReturn()).at("/data");
		assertThat(option.at("/total").asInt()).isEqualTo(1);
		JsonNode paged = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key).param("pageSize", "1")
				.param("page", "2")).andReturn()).at("/data");
		assertThat(paged.at("/items").size()).isEqualTo(1);
		assertThat(paged.at("/totalPages").asInt()).isEqualTo(2);
		mockMvc.perform(get(shop.pub() + "/products").param("sort", "bogus")).andExpect(status().isBadRequest());

		// T-13 detail, T-14 related, T-18 batch, T-19 availability, T-16 search
		String slug = json(mockMvc.perform(get(shop.pub() + "/products").param("q", key + " cheap")).andReturn())
				.at("/data/items/0/slug").asText();
		mockMvc.perform(get(shop.pub() + "/products/" + slug)).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.product.id").value(cheap))
				.andExpect(jsonPath("$.data.breadcrumbs[0].name").value("Home"))
				.andExpect(jsonPath("$.data.jsonLd['@type']").value("Product"));
		mockMvc.perform(get(shop.pub() + "/products/" + slug + "/related").param("limit", "3"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(3));
		mockMvc.perform(get(shop.pub() + "/products/batch").param("ids", cheap + ",not-an-id"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1));
		mockMvc.perform(get(shop.pub() + "/products/recently-viewed").param("ids", cheap))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(cheap));
		mockMvc.perform(get(shop.pub() + "/products/" + slug + "/availability").param("selections[size]", "M"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.available").value(true));
		mockMvc.perform(get(shop.pub() + "/products/" + slug + "/availability").param("selections[size]", "XXL"))
				.andExpect(jsonPath("$.data.available").value(false));
		mockMvc.perform(get(shop.pub() + "/search").param("q", key).param("limit", "5")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.products.length()").value(2));
		mockMvc.perform(get(shop.pub() + "/search/results").param("q", key)).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.total").value(2));

		// T-07 home, T-03 pages, T-11 category
		mockMvc.perform(get(shop.pub() + "/home")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.featured").isArray()).andExpect(jsonPath("$.data.categories").isArray());
		mockMvc.perform(get(shop.pub() + "/pages/shipping")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.body").isNotEmpty());
		mockMvc.perform(get(shop.pub() + "/pages/secret")).andExpect(status().isNotFound());
		String catSlug = json(mockMvc.perform(get(shop.pub() + "/categories")).andReturn()).at("/data/0/slug")
				.asText();
		mockMvc.perform(get(shop.pub() + "/categories/" + catSlug)).andExpect(status().isOk());

		// a draft product and a deleted store never show
		send(patch(shop.admin() + "/products/" + cheap), shop.owner(),
				mapper.createObjectNode().put("status", "draft")).andExpect(status().isOk());
		mockMvc.perform(get(shop.pub() + "/products/" + slug)).andExpect(status().isNotFound());
		StoreDocument store = stores.findById(shop.id()).orElseThrow();
		store.setStatus(StoreDocument.SUSPENDED);
		stores.save(store);
		mockMvc.perform(get(shop.pub() + "/config")).andExpect(status().isNotFound());
	}

	// ------------------------------------------------------------------ T-20, T-29, T-36, T-37

	@Test
	void pricingCouponsShippingAndCheckoutConfig() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Price "), "20.00", 50);
		createCoupon(shop, "TENOFF", "percentage", 10, 0, 0);
		createCoupon(shop, "BIG", "percentage", 10, 500, 0);
		createCoupon(shop, "USEDUP", "fixed", 5, 0, 1);

		// 4 x 20 = 80, 10 % off = 8, shipping 8 (80-8 < 100), tax on 72 = 7.20 -> 87.20
		ObjectNode body = mapper.createObjectNode().put("couponCode", "tenoff").put("delivery", "standard");
		body.putArray("lines").addObject().put("productId", p).put("quantity", 4).putObject("selections");
		mockMvc.perform(post(shop.pub() + "/cart/price").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.data.subtotal").value(80.0)).andExpect(jsonPath("$.data.discount").value(8.0))
				.andExpect(jsonPath("$.data.shipping").value(8.0)).andExpect(jsonPath("$.data.tax").value(7.2))
				.andExpect(jsonPath("$.data.total").value(87.2))
				.andExpect(jsonPath("$.data.coupon.applied").value(true))
				.andExpect(jsonPath("$.data.currency").value("USD"))
				.andExpect(jsonPath("$.data.lines[0].lineTotal").value(80.0));
		// pickup removes the fee; a coupon below its minimum is reported, not applied
		body.put("delivery", "pickup").put("couponCode", "BIG");
		mockMvc.perform(post(shop.pub() + "/cart/price").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(body))).andExpect(jsonPath("$.data.shipping").value(0.0))
				.andExpect(jsonPath("$.data.coupon.applied").value(false))
				.andExpect(jsonPath("$.data.coupon.reason").value("COUPON_MIN_NOT_MET"));
		// asking for more than the stock is a warning on the line
		ObjectNode more = mapper.createObjectNode();
		more.putArray("lines").addObject().put("productId", p).put("quantity", 60);
		mockMvc.perform(post(shop.pub() + "/cart/price").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(more))).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.lines[0].available").value(false))
				.andExpect(jsonPath("$.data.lines[0].warnings[0]").value("INSUFFICIENT_STOCK"));

		// T-29
		mockMvc.perform(post(shop.pub() + "/coupons/validate").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"tenoff\",\"subtotal\":200}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.valid").value(true)).andExpect(jsonPath("$.data.discount").value(20.0));
		mockMvc.perform(post(shop.pub() + "/coupons/validate").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"BIG\",\"subtotal\":100}")).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("COUPON_MIN_NOT_MET"));
		mockMvc.perform(post(shop.pub() + "/coupons/validate").contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"NOPE\",\"subtotal\":100}")).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("COUPON_NOT_FOUND"));

		// T-36, T-37
		mockMvc.perform(get(shop.pub() + "/shipping/quote").param("subtotal", "50")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data[0].price").value(8.0)).andExpect(jsonPath("$.data[1].id").value("pickup"));
		mockMvc.perform(get(shop.pub() + "/shipping/quote").param("subtotal", "150"))
				.andExpect(jsonPath("$.data[0].free").value(true));
		mockMvc.perform(get(shop.pub() + "/checkout/config")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.paymentMethods[0]").value("Cash on delivery"))
				.andExpect(jsonPath("$.data.pickupEnabled").value(true));
	}

	// ------------------------------------------------------------------ T-30 happy path + admin desk

	@Test
	void shopperOrdersAndTheDeskWorksIt() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Desk "), "20.00", 10, "S", "M");
		String other = createProduct(shop, unique("Other "), "5.00", 3);
		createCoupon(shop, "TENOFF", "percentage", 10, 0, 5);
		String email = unique("sara") + "@example.com";

		// there is no online payment yet
		place(shop, order(email, "Card", "standard", p, 1), UUID.randomUUID().toString())
				.andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("PAYMENT_METHOD_DISABLED"));

		ObjectNode first = order(email, "Cash on delivery", "standard", p, 4);
		first.put("couponCode", "TENOFF").put("marketingOptIn", true);
		first.withArray("lines").get(0).withObject("selections").put("size", "M");
		JsonNode placed = placeOk(shop, first);
		assertThat(placed.at("/number").asText()).isEqualTo("#1049");
		assertThat(placed.at("/total").decimalValue()).isEqualByComparingTo("87.20");
		assertThat(placed.at("/status").asText()).isEqualTo("pending");
		assertThat(placed.at("/payment/status").asText()).isEqualTo("pending");
		assertThat(stockOf(shop, p)).isEqualTo(6);

		// the second order is #1050 and, being cash too, is still to be paid
		JsonNode second = placeOk(shop, order(email.toUpperCase(), "Cash on delivery", "pickup", other, 1));
		assertThat(second.at("/number").asText()).isEqualTo("#1050");
		assertThat(second.at("/payment/status").asText()).isEqualTo("pending");
		assertThat(second.at("/total").decimalValue()).isEqualByComparingTo("5.50");

		// customer upserted by e-mail (one row), aggregates updated, coupon used
		JsonNode customers = json(send(get(shop.admin() + "/customers").param("q", email), shop.owner(), null)
				.andReturn()).at("/data/items");
		assertThat(customers.size()).isEqualTo(1);
		assertThat(customers.get(0).at("/ordersCount").asInt()).isEqualTo(2);
		assertThat(customers.get(0).at("/totalSpent").decimalValue()).isEqualByComparingTo("92.70");
		assertThat(customers.get(0).at("/marketingOptIn").asBoolean()).isTrue();
		JsonNode coupons = json(send(get(shop.admin() + "/discounts"), shop.owner(), null).andReturn()).at("/data");
		for (JsonNode c : coupons.isArray() ? coupons : coupons.at("/items")) {
			if ("TENOFF".equals(c.get("code").asText())) {
				assertThat(c.get("used").asInt()).isEqualTo(1);
			}
		}

		// guest lookup needs the matching e-mail; internal notes never leak
		String number = placed.at("/number").asText().substring(1);
		mockMvc.perform(get(shop.pub() + "/orders/" + number).param("email", email)).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.number").value("#1049")).andExpect(jsonPath("$.data.internalNote")
						.doesNotExist()).andExpect(jsonPath("$.data.lines[0].selections.size").value("M"));
		mockMvc.perform(get(shop.pub() + "/orders/" + number).param("email", "other@example.com"))
				.andExpect(status().isNotFound());
		mockMvc.perform(get(shop.pub() + "/orders/" + number)).andExpect(status().isNotFound());

		// L-01 list, facets, filters, L-02, L-12
		JsonNode list = json(send(get(shop.admin() + "/orders"), shop.owner(), null).andExpect(status().isOk())
				.andReturn()).at("/data");
		assertThat(list.at("/total").asInt()).isEqualTo(2);
		assertThat(list.at("/items/0/number").asText()).isEqualTo("#1050");
		assertThat(list.at("/facets/pending").asInt()).isEqualTo(2);
		assertThat(json(send(get(shop.admin() + "/orders").param("q", "1049"), shop.owner(), null).andReturn())
				.at("/data/total").asInt()).isEqualTo(1);
		assertThat(json(send(get(shop.admin() + "/orders").param("sort", "number"), shop.owner(), null)
				.andReturn()).at("/data/items/0/number").asText()).isEqualTo("#1049");
		assertThat(json(send(get(shop.admin() + "/orders").param("minTotal", "50"), shop.owner(), null).andReturn())
				.at("/data/total").asInt()).isEqualTo(1);
		assertThat(json(send(get(shop.admin() + "/orders").param("paymentStatus", "paid"), shop.owner(), null)
				.andReturn()).at("/data/total").asInt()).isZero();
		JsonNode stats = json(send(get(shop.admin() + "/orders/stats"), shop.owner(), null).andReturn()).at("/data");
		assertThat(stats.at("/unreadNew").asInt()).isEqualTo(2);
		String firstId = placed.at("/orderId").asText();
		JsonNode detail = adminOrder(shop, "1049");
		assertThat(detail.at("/id").asText()).isEqualTo(firstId);
		assertThat(detail.at("/lines/0/title").asText()).startsWith("Desk ");
		assertThat(detail.at("/customer/ordersCount").asInt()).isEqualTo(2);
		assertThat(json(send(get(shop.admin() + "/orders/stats"), shop.owner(), null).andReturn())
				.at("/data/unreadNew").asInt()).isEqualTo(1);

		// L-04 transitions: pending -> confirmed -> shipped -> delivered; everything else is 422
		moveTo(shop, firstId, "shipped", 422);
		moveTo(shop, firstId, "confirmed", 200);
		moveTo(shop, firstId, "confirmed", 422);
		send(patch(shop.admin() + "/orders/" + firstId), shop.owner(),
				mapper.createObjectNode().put("trackingNumber", "TRK123").put("carrier", "DHL"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.trackingNumber").value("TRK123"));
		moveTo(shop, firstId, "shipped", 200);
		send(post(shop.admin() + "/orders/" + firstId + "/notes"), shop.owner(),
				mapper.createObjectNode().put("note", "Gift wrap please")).andExpect(status().isCreated());
		moveTo(shop, firstId, "delivered", 200);
		moveTo(shop, firstId, "pending", 422);
		moveTo(shop, firstId, "cancelled", 422);
		moveTo(shop, firstId, "nonsense", 400);
		JsonNode done = adminOrder(shop, firstId);
		assertThat(done.at("/status").asText()).isEqualTo("delivered");
		assertThat(done.at("/paymentStatus").asText()).isEqualTo("paid");
		assertThat(done.at("/timeline").size()).isGreaterThanOrEqualTo(5);
		// guests see the steps but not the staff note
		JsonNode guest = json(mockMvc.perform(get(shop.pub() + "/orders/" + number).param("email", email))
				.andReturn()).at("/data");
		assertThat(guest.at("/trackingNumber").asText()).isEqualTo("TRK123");
		assertThat(guest.toString()).doesNotContain("Gift wrap");

		// cancel the second order: stock returns once, customer totals and the second cancel is refused
		String secondId = second.at("/orderId").asText();
		assertThat(stockOf(shop, other)).isEqualTo(2);
		moveTo(shop, secondId, "cancelled", 200);
		assertThat(stockOf(shop, other)).isEqualTo(3);
		moveTo(shop, secondId, "cancelled", 422);
		assertThat(stockOf(shop, other)).isEqualTo(3);

		// L-07 refund (only a paid order: the delivered one), L-10 CSV, L-11 PDF
		send(post(shop.admin() + "/orders/" + firstId + "/refund"), shop.owner(),
				mapper.createObjectNode().put("reason", "Customer asked").put("restock", false))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.paymentStatus").value("refunded"));
		send(post(shop.admin() + "/orders/" + firstId + "/refund"), shop.owner(),
				mapper.createObjectNode().put("reason", "twice")).andExpect(status().isUnprocessableEntity());
		send(post(shop.admin() + "/orders/" + firstId + "/refund"), shop.owner(),
				mapper.createObjectNode().put("reason", "x").put("amount", 9999)).andExpect(status().isBadRequest());
		String csv = send(get(shop.admin() + "/orders/export"), shop.owner(), null).andExpect(status().isOk())
				.andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv"))).andReturn().getResponse()
				.getContentAsString(StandardCharsets.UTF_8);
		assertThat(csv).contains("#1049").contains("#1050").contains("Number,Date,Customer");
		byte[] pdf = send(get(shop.admin() + "/orders/" + firstId + "/invoice"), shop.owner(), null)
				.andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"))
				.andReturn().getResponse().getContentAsByteArray();
		assertThat(new String(pdf, 0, 8, StandardCharsets.ISO_8859_1)).startsWith("%PDF-1.4");

		// L-09 bulk: an order that cannot move is reported, not fatal; L-13 only deletes cancelled orders
		JsonNode bulk = json(send(post(shop.admin() + "/orders/bulk"), shop.owner(),
				mapper.createObjectNode().put("action", "cancel").set("ids", mapper.createArrayNode().add(firstId)
						.add(secondId))).andExpect(status().isOk()).andReturn()).at("/data");
		assertThat(bulk.at("/succeeded").size()).isZero();
		assertThat(bulk.at("/failed").size()).isEqualTo(2);
		assertThat(bulk.at("/failed/0/code").asText()).isEqualTo("INVALID_TRANSITION");
		send(delete(shop.admin() + "/orders/" + firstId), shop.owner(), null).andExpect(status().isConflict());
		send(delete(shop.admin() + "/orders/" + secondId), shop.owner(), null).andExpect(status().isNoContent());
		send(get(shop.admin() + "/orders/" + secondId), shop.owner(), null).andExpect(status().isNotFound());
	}

	@Test
	void customerCancelsAPendingOrderAndStockReturns() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Cancel "), "20.00", 4);
		createCoupon(shop, "ONCE", "fixed", 5, 0, 1);
		String email = unique("c") + "@example.com";
		ObjectNode body = order(email, "Cash on delivery", "standard", p, 3).put("couponCode", "ONCE");
		JsonNode placed = placeOk(shop, body);
		assertThat(stockOf(shop, p)).isEqualTo(1);
		// the coupon is single use: a second order with it fails and takes no stock
		place(shop, order(unique("d") + "@example.com", "Cash on delivery", "standard", p, 1).put("couponCode",
				"ONCE"), UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("COUPON_LIMIT_REACHED"));
		assertThat(stockOf(shop, p)).isEqualTo(1);
		String number = placed.at("/number").asText().substring(1);
		mockMvc.perform(post(shop.pub() + "/orders/" + number + "/cancel").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"wrong@example.com\"}")).andExpect(status().isNotFound());
		mockMvc.perform(post(shop.pub() + "/orders/" + number + "/cancel").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value("cancelled"));
		assertThat(stockOf(shop, p)).isEqualTo(4);
		// usage given back: the code works again
		place(shop, order(unique("e") + "@example.com", "Cash on delivery", "standard", p, 1).put("couponCode",
				"ONCE"), UUID.randomUUID().toString()).andExpect(status().isCreated());
		// once confirmed, the shopper can no longer cancel
		String again = json(place(shop, order(email, "Cash on delivery", "standard", p, 1), UUID.randomUUID()
				.toString()).andReturn()).at("/data/number").asText().substring(1);
		String id = json(mockMvc.perform(get(shop.pub() + "/orders/" + again).param("email", email)).andReturn())
				.at("/data/orderId").asText();
		moveTo(shop, id, "confirmed", 200);
		mockMvc.perform(post(shop.pub() + "/orders/" + again + "/cancel").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\"}")).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
	}

	// ------------------------------------------------------------------ idempotency, concurrency, validation

	@Test
	void sameIdempotencyKeyReturnsTheSameOrderAndTakesStockOnce() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Idem "), "10.00", 10);
		ObjectNode body = order(unique("i") + "@example.com", "Cash on delivery", "standard", p, 2);
		String key = UUID.randomUUID().toString();
		JsonNode a = json(place(shop, body, key).andExpect(status().isCreated()).andReturn()).at("/data");
		MvcResult replay = place(shop, body, key).andExpect(status().isCreated())
				.andExpect(header().string("Idempotent-Replayed", "true")).andReturn();
		assertThat(json(replay).at("/data/orderId").asText()).isEqualTo(a.at("/orderId").asText());
		assertThat(json(replay).at("/data/number").asText()).isEqualTo(a.at("/number").asText());
		assertThat(stockOf(shop, p)).isEqualTo(8);
		assertThat(json(send(get(shop.admin() + "/orders"), shop.owner(), null).andReturn()).at("/data/total")
				.asInt()).isEqualTo(1);
		// the same key with another body is refused; the header is mandatory for shoppers
		ObjectNode changed = body.deepCopy();
		((ObjectNode) changed.withArray("lines").get(0)).put("quantity", 3);
		place(shop, changed, key).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
		mockMvc.perform(post(shop.pub() + "/orders").header("X-Forwarded-For", freshIp())
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
				.andExpect(status().isBadRequest());
		// a failed attempt does not burn the key: after the fix the same key works
		String key2 = UUID.randomUUID().toString();
		ObjectNode greedy = order(unique("g") + "@example.com", "Cash on delivery", "standard", p, 50);
		place(shop, greedy, key2).andExpect(status().isUnprocessableEntity());
		place(shop, order(unique("h") + "@example.com", "Cash on delivery", "standard", p, 1), key2)
				.andExpect(status().isCreated());
		assertThat(stockOf(shop, p)).isEqualTo(7);
	}

	@Test
	void twoParallelOrdersForTheLastUnitLetExactlyOneWin() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Last "), "30.00", 1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch gate = new CountDownLatch(1);
		List<Callable<MvcResult>> jobs = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			ObjectNode body = order(unique("r") + "@example.com", "Cash on delivery", "standard", p, 1);
			String key = UUID.randomUUID().toString();
			jobs.add(() -> {
				gate.await();
				return place(shop, body, key).andReturn();
			});
		}
		List<Future<MvcResult>> futures = new ArrayList<>();
		jobs.forEach(j -> futures.add(pool.submit(j)));
		gate.countDown();
		List<Integer> codes = new ArrayList<>();
		MvcResult loser = null;
		for (Future<MvcResult> f : futures) {
			MvcResult r = f.get();
			codes.add(r.getResponse().getStatus());
			if (r.getResponse().getStatus() != 201) {
				loser = r;
			}
		}
		pool.shutdown();
		assertThat(codes).containsExactlyInAnyOrder(201, 422);
		JsonNode problem = json(loser);
		assertThat(problem.at("/code").asText()).isEqualTo("OUT_OF_STOCK");
		assertThat(problem.at("/productId").asText()).isEqualTo(p);
		assertThat(problem.at("/available").asInt()).isZero();
		assertThat(stockOf(shop, p)).isZero();
		assertThat(json(send(get(shop.admin() + "/orders"), shop.owner(), null).andReturn()).at("/data/total")
				.asInt()).isEqualTo(1);
	}

	@Test
	void checkoutRulesAreEnforcedOnTheServer() throws Exception {
		Shop shop = shop();
		String p = createProduct(shop, unique("Rules "), "20.00", 5, "S", "M");
		String email = unique("v") + "@example.com";
		// terms, e-mail, quantity, empty cart: 400 with the offending fields
		ObjectNode bad = order("not-an-email", "Cash on delivery", "standard", p, 0);
		bad.put("acceptTerms", false);
		JsonNode errors = json(place(shop, bad, UUID.randomUUID().toString()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED")).andReturn()).at("/errors");
		assertThat(errors.findValuesAsText("field")).contains("email", "acceptTerms", "lines[0].quantity");
		ObjectNode empty = order(email, "Cash on delivery", "standard");
		place(shop, empty, UUID.randomUUID().toString()).andExpect(status().isBadRequest());
		// payment method and pickup toggles
		place(shop, order(email, "Bitcoin", "standard", p, 1), UUID.randomUUID().toString())
				.andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("PAYMENT_METHOD_DISABLED"));
		StoreDocument store = stores.findById(shop.id()).orElseThrow();
		store.getSettings().setPickupEnabled(false);
		stores.save(store);
		place(shop, order(email, "Cash on delivery", "pickup", p, 1), UUID.randomUUID().toString())
				.andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PICKUP_DISABLED"));
		// variant option must exist
		ObjectNode variant = order(email, "Cash on delivery", "standard", p, 1);
		variant.withArray("lines").get(0).withObject("selections").put("size", "XXL");
		place(shop, variant, UUID.randomUUID().toString()).andExpect(status().isBadRequest());
		// coupon codes
		createCoupon(shop, "BIG", "fixed", 5, 500, 0);
		place(shop, order(email, "Cash on delivery", "standard", p, 1).put("couponCode", "BIG"),
				UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("COUPON_MIN_NOT_MET"));
		place(shop, order(email, "Cash on delivery", "standard", p, 1).put("couponCode", "GHOST"),
				UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("COUPON_NOT_FOUND"));
		// the client's idea of the total is checked: 1 x 20 + 8 shipping + 2 tax = 30
		ObjectNode stale = order(email, "Cash on delivery", "standard", p, 1);
		stale.put("expectedTotal", 12.34);
		place(shop, stale, UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("PRICE_CHANGED")).andExpect(jsonPath("$.total").value(30.0));
		ObjectNode fresh = order(email, "Cash on delivery", "standard", p, 1);
		fresh.put("expectedTotal", 30.00);
		place(shop, fresh, UUID.randomUUID().toString()).andExpect(status().isCreated());
		// nothing above took stock, the order that went through took one unit
		assertThat(stockOf(shop, p)).isEqualTo(4);
		// a price change after pricing flips the stored total, never the client's
		send(patch(shop.admin() + "/products/" + p), shop.owner(), mapper.createObjectNode().put("price", 25))
				.andExpect(status().isOk());
		JsonNode afterRise = placeOk(shop, order(email, "Cash on delivery", "standard", p, 1));
		assertThat(afterRise.at("/total").decimalValue()).isEqualByComparingTo("35.50");
	}

	// ------------------------------------------------------------------ tenants, roles, limits

	@Test
	void storesAreIsolatedAndRolesAreEnforced() throws Exception {
		Shop a = shop();
		Shop b = shop();
		String productA = createProduct(a, unique("A "), "10.00", 5);
		createProduct(b, unique("B "), "10.00", 5);
		JsonNode placed = placeOk(a, order(unique("t") + "@example.com", "Cash on delivery", "standard", productA, 1));
		String orderA = placed.at("/orderId").asText();

		// A's product id in B's cart: refused at checkout, flagged when priced
		place(b, order(unique("t") + "@example.com", "Cash on delivery", "standard", productA, 1),
				UUID.randomUUID().toString()).andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("PRODUCT_UNAVAILABLE"));
		ObjectNode pricing = mapper.createObjectNode();
		pricing.putArray("lines").addObject().put("productId", productA).put("quantity", 1);
		mockMvc.perform(post(b.pub() + "/cart/price").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(pricing))).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.lines[0].warnings[0]").value("UNAVAILABLE"))
				.andExpect(jsonPath("$.data.subtotal").value(0.0));
		assertThat(stockOf(a, productA)).isEqualTo(4);
		// B's guest page cannot see A's order, B's owner gets 404 on every A order route
		String number = placed.at("/number").asText().substring(1);
		mockMvc.perform(get(b.pub() + "/orders/" + number).param("email", "x@example.com"))
				.andExpect(status().isNotFound());
		String store = "/api/v1/stores/" + a.id() + "/orders";
		for (MockHttpServletRequestBuilder request : List.of(get(store), get(store + "/" + orderA),
				get(store + "/stats"), get(store + "/export"), get(store + "/" + orderA + "/invoice"))) {
			send(request, b.owner(), null).andExpect(status().isNotFound());
		}
		send(patch(store + "/" + orderA + "/status"), b.owner(), mapper.createObjectNode().put("status", "confirmed"))
				.andExpect(status().isNotFound());
		send(post(store + "/bulk"), b.owner(), mapper.createObjectNode().put("action", "confirm")
				.set("ids", mapper.createArrayNode().add(orderA))).andExpect(status().isNotFound());
		send(delete(store + "/" + orderA), b.owner(), null).andExpect(status().isNotFound());
		assertThat(adminOrder(a, orderA).at("/status").asText()).isEqualTo("pending");
		// no token at all
		mockMvc.perform(get(store)).andExpect(status().isUnauthorized());

		// SUPPORT can read and move orders, not refund, bulk, export, create or delete
		Account support = member(a, StoreRole.SUPPORT);
		send(get(store), support, null).andExpect(status().isOk());
		send(patch(store + "/" + orderA + "/status"), support, mapper.createObjectNode().put("status", "confirmed"))
				.andExpect(status().isOk());
		send(post(store + "/" + orderA + "/refund"), support, mapper.createObjectNode().put("reason", "x"))
				.andExpect(status().isForbidden());
		send(post(store + "/bulk"), support, mapper.createObjectNode().put("action", "ship")
				.set("ids", mapper.createArrayNode().add(orderA))).andExpect(status().isForbidden());
		send(get(store + "/export"), support, null).andExpect(status().isForbidden());
		send(post(store), support, order("m@example.com", "Cash on delivery", "standard", productA, 1))
				.andExpect(status().isForbidden());
		send(delete(store + "/" + orderA), support, null).andExpect(status().isForbidden());
		// MANAGER creates a phone order (no terms needed), it is marked as admin-sourced
		Account manager = member(a, StoreRole.MANAGER);
		ObjectNode phone = order("walkin@example.com", "Cash on delivery", "standard", productA, 1);
		phone.put("acceptTerms", false);
		JsonNode created = json(send(post(store), manager, phone).andExpect(status().isCreated()).andReturn())
				.at("/data");
		assertThat(adminOrder(a, created.at("/orderId").asText()).at("/source").asText()).isEqualTo("admin");
		// demo-only routes do not exist without DEMO_MODE
		mockMvc.perform(post(a.pub() + "/payments/simulate").contentType(MediaType.APPLICATION_JSON)
				.content("{\"orderId\":\"" + orderA + "\",\"outcome\":\"paid\"}")).andExpect(status().isNotFound());
	}

	@Test
	void orderPlacementIsRateLimitedPerClientAndStore() throws Exception {
		Shop shop = shop();
		String ip = "10.99.88.77";
		int limited = 0;
		for (int i = 0; i < 12; i++) {
			MvcResult r = mockMvc.perform(post(shop.pub() + "/orders").header("X-Forwarded-For", ip)
					.header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
					.content("{}")).andReturn();
			if (r.getResponse().getStatus() == 429) {
				limited++;
				assertThat(r.getResponse().getHeader("Retry-After")).isNotNull();
			}
		}
		assertThat(limited).isEqualTo(2);
	}
}
