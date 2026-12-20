package com.attia.advanced_auth_api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreMemberRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Phase 2 contract: products, categories, customers, discounts, media, tenant isolation and the role matrix. */
class CatalogApiIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;
	@Autowired
	private StoreMemberRepository members;

	private record Shop(Account owner, String id, List<String> categoryIds) {
	}

	// ------------------------------------------------------------------ helpers

	private Shop shop() throws Exception {
		Account owner = registerAndLogin();
		ObjectNode body = mapper.createObjectNode();
		ObjectNode identity = body.putObject("identity");
		identity.put("name", "Rose Atelier");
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
		String id = json(created).at("/data/store/id").asText();
		MvcResult cats = mockMvc.perform(get("/api/v1/stores/" + id + "/categories")
				.header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isOk()).andReturn();
		List<String> ids = new ArrayList<>();
		json(cats).at("/data").forEach(c -> ids.add(c.get("id").asText()));
		assertThat(ids).hasSizeGreaterThanOrEqualTo(2);
		return new Shop(owner, id, ids);
	}

	private Account member(Shop shop, StoreRole role) throws Exception {
		Account account = registerAndLogin();
		members.save(StoreMemberDocument.builder().storeId(shop.id()).userId(account.id()).role(role).build());
		return account;
	}

	private ResultActions send(MockHttpServletRequestBuilder request, Account account, Object body)
			throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, bearer(account));
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
		}
		return mockMvc.perform(request);
	}

	private ObjectNode product(Shop shop, String title, String sku) {
		ObjectNode body = mapper.createObjectNode();
		body.put("title", title);
		body.put("description", "A fine product.");
		body.put("price", 19.9);
		body.put("stock", 12);
		body.put("sku", sku);
		body.put("categoryId", shop.categoryIds().get(0));
		body.put("status", "active");
		body.putArray("tags").add("Gift").add("new");
		return body;
	}

	private String createProduct(Shop shop, String title, String sku) throws Exception {
		MvcResult result = send(post(products(shop)), shop.owner(), product(shop, title, sku))
				.andExpect(status().isCreated()).andReturn();
		return json(result).at("/data/id").asText();
	}

	private static String products(Shop shop) {
		return "/api/v1/stores/" + shop.id() + "/products";
	}

	private static String unique(String prefix) {
		return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
	}

	private byte[] png(int width, int height) throws Exception {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < width; x++) {
			for (int y = 0; y < height; y++) {
				image.setRGB(x, y, 0xff000000 | (x * 3 << 16) | (y * 5 << 8) | 0x80);
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, "png", out);
		return out.toByteArray();
	}

	private ResultActions upload(Shop shop, Account account, String name, String type, byte[] bytes)
			throws Exception {
		return mockMvc.perform(multipart("/api/v1/media").file(new MockMultipartFile("file", name, type, bytes))
				.param("storeId", shop.id()).param("kind", "product").header(HttpHeaders.AUTHORIZATION,
						bearer(account)));
	}

	// ------------------------------------------------------------------ products

	@Test
	void productLifecycleCreateReadUpdatePatchDelete() throws Exception {
		Shop shop = shop();
		MvcResult created = send(post(products(shop)), shop.owner(), product(shop, "Midnight Oud", "OUD-1"))
				.andExpect(status().isCreated()).andExpect(header().exists(HttpHeaders.ETAG))
				.andExpect(jsonPath("$.data.slug").value("midnight-oud"))
				.andExpect(jsonPath("$.data.price").value(19.9))
				.andExpect(jsonPath("$.data.tags[0]").value("gift")).andReturn();
		String id = json(created).at("/data/id").asText();
		String etag = created.getResponse().getHeader(HttpHeaders.ETAG);

		send(get(products(shop) + "/" + id), shop.owner(), null).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.title").value("Midnight Oud"));
		send(get(products(shop) + "/midnight-oud"), shop.owner(), null).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(id));

		ObjectNode replace = product(shop, "Midnight Oud II", "OUD-1");
		replace.put("slug", "midnight-oud-ii");
		replace.put("compareAtPrice", 29.5);
		send(put(products(shop) + "/" + id).header(HttpHeaders.IF_MATCH, etag), shop.owner(), replace)
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.slug").value("midnight-oud-ii"))
				.andExpect(jsonPath("$.data.compareAtPrice").value(29.5));

		ObjectNode patchBody = mapper.createObjectNode();
		patchBody.put("price", 25);
		patchBody.put("status", "draft");
		patchBody.putNull("compareAtPrice");
		send(patch(products(shop) + "/" + id), shop.owner(), patchBody).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.price").value(25.0)).andExpect(jsonPath("$.data.status").value("draft"))
				.andExpect(jsonPath("$.data.compareAtPrice").doesNotExist())
				.andExpect(jsonPath("$.data.title").value("Midnight Oud II"));

		send(delete(products(shop) + "/" + id), shop.owner(), null).andExpect(status().isNoContent());
		send(get(products(shop) + "/" + id), shop.owner(), null).andExpect(status().isNotFound());
		// the slug and the sku are free again after a soft delete
		send(post(products(shop)), shop.owner(), product(shop, "Midnight Oud II", "OUD-1"))
				.andExpect(status().isCreated());
	}

	@Test
	void staleIfMatchIsRejected() throws Exception {
		Shop shop = shop();
		String id = createProduct(shop, "Stale Test", unique("ST-"));
		send(patch(products(shop) + "/" + id).header(HttpHeaders.IF_MATCH, "\"1\""), shop.owner(),
				mapper.createObjectNode().put("price", 3)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STALE_VERSION"));
	}

	@Test
	void slugAndSkuAreUniquePerStoreAndConflictsNameTheField() throws Exception {
		Shop shop = shop();
		createProduct(shop, "Amber Wood", "AMB-1");
		ObjectNode sameSlug = product(shop, "Other", "AMB-2");
		sameSlug.put("slug", "amber-wood");
		send(post(products(shop)), shop.owner(), sameSlug).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SLUG_TAKEN")).andExpect(jsonPath("$.errors[0].field")
						.value("slug"));
		send(post(products(shop)), shop.owner(), product(shop, "Third", "AMB-1")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SKU_TAKEN")).andExpect(jsonPath("$.errors[0].field")
						.value("sku"));
		// an omitted slug is generated and made unique
		send(post(products(shop)), shop.owner(), product(shop, "Amber Wood", "AMB-3"))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.data.slug").value("amber-wood-2"));
		// the same slug and sku are fine in another store
		Shop other = shop();
		send(post(products(other)), other.owner(), product(other, "Amber Wood", "AMB-1"))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.data.slug").value("amber-wood"));

		send(get(products(shop) + "/slug-available?slug=amber-wood"), shop.owner(), null)
				.andExpect(jsonPath("$.data.available").value(false));
		send(get(products(shop) + "/slug-available?slug=brand-new"), shop.owner(), null)
				.andExpect(jsonPath("$.data.available").value(true));
		send(get(products(shop) + "/sku-available?sku=AMB-1"), shop.owner(), null)
				.andExpect(jsonPath("$.data.available").value(false));
		send(get(products(shop) + "/sku-available?sku=ZZZ-9"), shop.owner(), null)
				.andExpect(jsonPath("$.data.available").value(true));
	}

	@Test
	void validationMatrixReturnsFieldErrors() throws Exception {
		Shop shop = shop();
		record Case(String field, java.util.function.Consumer<ObjectNode> mutate) {
		}
		List<Case> cases = List.of(
				new Case("title", b -> b.put("title", "x")),
				new Case("title", b -> b.put("title", "t".repeat(121))),
				new Case("price", b -> b.put("price", -1)),
				new Case("price", b -> b.remove("price")),
				new Case("compareAtPrice", b -> b.put("compareAtPrice", 10)),
				new Case("compareAtPrice", b -> b.put("compareAtPrice", 19.9)),
				new Case("stock", b -> b.put("stock", -4)),
				new Case("stock", b -> b.remove("stock")),
				new Case("sku", b -> b.put("sku", "")),
				new Case("sku", b -> b.put("sku", "has spaces")),
				new Case("slug", b -> b.put("slug", "Not A Slug!")),
				new Case("categoryId", b -> b.put("categoryId", "000000000000000000000000")),
				new Case("categoryId", b -> b.remove("categoryId")),
				new Case("status", b -> b.put("status", "sold-out")),
				new Case("images", b -> {
					ArrayNode images = b.putArray("images");
					for (int i = 0; i < 11; i++) {
						images.addObject().put("url", "https://example.com/" + i + ".jpg");
					}
				}),
				new Case("variants", b -> {
					ArrayNode groups = b.putArray("variants");
					for (int i = 0; i < 4; i++) {
						groups.addObject().put("name", "G" + i).putArray("options").add("a");
					}
				}),
				new Case("variants[0].options", b -> {
					ArrayNode options = b.putArray("variants").addObject().put("name", "Size").putArray("options");
					for (int i = 0; i < 21; i++) {
						options.add("o" + i);
					}
				}),
				new Case("images[0].url", b -> b.putArray("images").addObject().put("url", "javascript:alert(1)")),
				new Case("images[0].assetId", b -> b.putArray("images").addObject().put("assetId",
						"000000000000000000000000")));
		for (Case c : cases) {
			ObjectNode body = product(shop, "Valid Title", unique("V-"));
			c.mutate().accept(body);
			MvcResult result = send(post(products(shop)), shop.owner(), body).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("VALIDATION_FAILED")).andReturn();
			List<String> fields = new ArrayList<>();
			json(result).at("/errors").forEach(e -> fields.add(e.get("field").asText()));
			assertThat(fields).as("fields for %s", c.field()).contains(c.field());
		}
		// ten images, three groups and twenty options are the allowed maximum
		ObjectNode max = product(shop, "Maximum", unique("M-"));
		ArrayNode images = max.putArray("images");
		for (int i = 0; i < 10; i++) {
			images.addObject().put("url", "https://example.com/" + i + ".jpg");
		}
		ArrayNode groups = max.putArray("variants");
		for (int i = 0; i < 3; i++) {
			ArrayNode options = groups.addObject().put("name", "G" + i).putArray("options");
			for (int o = 0; o < 20; o++) {
				options.add("o" + o);
			}
		}
		send(post(products(shop)), shop.owner(), max).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.images.length()").value(10))
				.andExpect(jsonPath("$.data.variants.length()").value(3));
	}

	@Test
	void listFiltersSortsAndPagesOnTheServer() throws Exception {
		Shop shop = shop();
		String cheap = createProduct(shop, "Zeta Cheap", unique("L-"));
		send(patch(products(shop) + "/" + cheap), shop.owner(), mapper.createObjectNode().put("price", 1)
				.put("stock", 0)).andExpect(status().isOk());
		createProduct(shop, "Alpha Costly", unique("L-"));
		send(get(products(shop) + "?q=zeta"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(1));
		send(get(products(shop) + "?stock=out"), shop.owner(), null)
				.andExpect(jsonPath("$.data.items[0].id").value(cheap));
		send(get(products(shop) + "?stock=out&q=alpha"), shop.owner(), null)
				.andExpect(jsonPath("$.data.total").value(0));
		send(get(products(shop) + "?maxPrice=2&q=a"), shop.owner(), null)
				.andExpect(jsonPath("$.data.total").value(1));
		send(get(products(shop) + "?tag=gift&pageSize=2&page=1&sort=title"), shop.owner(), null)
				.andExpect(jsonPath("$.data.items.length()").value(2)).andExpect(jsonPath("$.data.pageSize")
						.value(2)).andExpect(jsonPath("$.data.items[0].title").value("Alpha Costly"));
		send(get(products(shop) + "?sort=-price&q=a&tag=gift"), shop.owner(), null)
				.andExpect(jsonPath("$.data.items[0].title").value("Alpha Costly"));
		send(get(products(shop) + "?sort=password"), shop.owner(), null).andExpect(status().isBadRequest());
		send(get(products(shop) + "?stock=maybe"), shop.owner(), null).andExpect(status().isBadRequest());
		send(get(products(shop) + "/tags"), shop.owner(), null).andExpect(jsonPath("$.data[?(@=='gift')]")
				.exists());
		MvcResult csv = send(get(products(shop) + "/export?format=csv&q=alpha"), shop.owner(), null)
				.andExpect(status().isOk()).andReturn();
		String text = csv.getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(text).contains("Alpha Costly").doesNotContain("Zeta Cheap");
	}

	@Test
	void lowStockFilterUsesTheThresholdOrFive() throws Exception {
		Shop shop = shop();
		ObjectNode lowDefault = product(shop, "Low Default", unique("LS-"));
		lowDefault.put("stock", 3);
		send(post(products(shop)), shop.owner(), lowDefault).andExpect(status().isCreated());
		ObjectNode lowCustom = product(shop, "Low Custom", unique("LS-"));
		lowCustom.put("stock", 9);
		lowCustom.put("lowStockThreshold", 10);
		send(post(products(shop)), shop.owner(), lowCustom).andExpect(status().isCreated());
		ObjectNode fine = product(shop, "Fine Stock", unique("LS-"));
		fine.put("stock", 9);
		send(post(products(shop)), shop.owner(), fine).andExpect(status().isCreated());
		MvcResult result = send(get(products(shop) + "?stock=low&q=" + "Low "), shop.owner(), null)
				.andExpect(jsonPath("$.data.total").value(2)).andReturn();
		assertThat(json(result).at("/data/items").findValuesAsText("title")).containsExactlyInAnyOrder("Low Default",
				"Low Custom");
	}

	@Test
	void stockAdjustmentsAreLoggedAndNeverGoNegative() throws Exception {
		Shop shop = shop();
		String id = createProduct(shop, "Stock Item", unique("SK-"));
		send(patch(products(shop) + "/" + id + "/stock"), shop.owner(),
				mapper.createObjectNode().put("delta", -5).put("reason", "damaged")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.before").value(12)).andExpect(jsonPath("$.data.after").value(7));
		send(patch(products(shop) + "/" + id + "/stock"), shop.owner(),
				mapper.createObjectNode().put("set", 40)).andExpect(jsonPath("$.data.after").value(40));
		send(patch(products(shop) + "/" + id + "/stock"), shop.owner(),
				mapper.createObjectNode().put("delta", -41)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("delta"));
		send(patch(products(shop) + "/" + id + "/stock"), shop.owner(),
				mapper.createObjectNode().put("delta", 1).put("set", 1)).andExpect(status().isBadRequest());
		send(get(products(shop) + "/" + id), shop.owner(), null).andExpect(jsonPath("$.data.stock").value(40));
		send(get(products(shop) + "/" + id + "/stock-history"), shop.owner(), null)
				.andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items[1].reason")
						.value("damaged"));
	}

	@Test
	void duplicateCreatesADraftWithNewSlugAndSku() throws Exception {
		Shop shop = shop();
		String id = createProduct(shop, "Original", "ORIG-1");
		send(post(products(shop) + "/" + id + "/duplicate"), shop.owner(), null).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.status").value("draft"))
				.andExpect(jsonPath("$.data.slug").value("original-copy"))
				.andExpect(jsonPath("$.data.sku").value("ORIG-1-copy"));
		send(post(products(shop) + "/" + id + "/duplicate"), shop.owner(), null).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.slug").value("original-copy-2"))
				.andExpect(jsonPath("$.data.sku").value("ORIG-1-copy-2"));
	}

	@Test
	void bulkActionsReportPartialFailure() throws Exception {
		Shop shop = shop();
		String a = createProduct(shop, "Bulk A", unique("B-"));
		String b = createProduct(shop, "Bulk B", unique("B-"));
		String missing = "000000000000000000000000";
		ObjectNode unpublish = mapper.createObjectNode().put("action", "unpublish");
		unpublish.putArray("ids").add(a).add(missing).add(b);
		MvcResult result = send(post(products(shop) + "/bulk"), shop.owner(), unpublish)
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.succeeded.length()").value(2))
				.andExpect(jsonPath("$.data.failed.length()").value(1))
				.andExpect(jsonPath("$.data.failed[0].id").value(missing))
				.andExpect(jsonPath("$.data.failed[0].code").value("NOT_FOUND")).andReturn();
		assertThat(json(result).at("/data/succeeded").findValuesAsText("")).isEmpty();
		send(get(products(shop) + "/" + a), shop.owner(), null).andExpect(jsonPath("$.data.status").value("draft"));

		ObjectNode price = mapper.createObjectNode().put("action", "price-adjust");
		price.putArray("ids").add(a);
		price.putObject("payload").put("mode", "percent").put("value", -10);
		send(post(products(shop) + "/bulk"), shop.owner(), price).andExpect(status().isOk());
		send(get(products(shop) + "/" + a), shop.owner(), null).andExpect(jsonPath("$.data.price").value(17.91));

		ObjectNode tag = mapper.createObjectNode().put("action", "add-tag");
		tag.putArray("ids").add(a).add(b);
		tag.putObject("payload").put("tag", "Sale");
		send(post(products(shop) + "/bulk"), shop.owner(), tag).andExpect(jsonPath("$.data.succeeded.length()")
				.value(2));
		send(get(products(shop) + "?tag=sale"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(2));

		ObjectNode bad = mapper.createObjectNode().put("action", "teleport");
		bad.putArray("ids").add(a);
		send(post(products(shop) + "/bulk"), shop.owner(), bad).andExpect(status().isBadRequest());
		ObjectNode noIds = mapper.createObjectNode().put("action", "publish");
		noIds.putArray("ids");
		send(post(products(shop) + "/bulk"), shop.owner(), noIds).andExpect(status().isBadRequest());
		ObjectNode category = mapper.createObjectNode().put("action", "set-category");
		category.putArray("ids").add(a);
		category.putObject("payload").put("categoryId", shop.categoryIds().get(1));
		send(post(products(shop) + "/bulk"), shop.owner(), category).andExpect(status().isOk());
		send(get(products(shop) + "/" + a), shop.owner(), null)
				.andExpect(jsonPath("$.data.categoryId").value(shop.categoryIds().get(1)));
		ObjectNode del = mapper.createObjectNode().put("action", "delete");
		del.putArray("ids").add(a).add(b);
		send(post(products(shop) + "/bulk"), shop.owner(), del).andExpect(jsonPath("$.data.succeeded.length()")
				.value(2));
		send(get(products(shop) + "/" + b), shop.owner(), null).andExpect(status().isNotFound());
	}

	// ------------------------------------------------------------------ categories

	@Test
	void categoriesCreateReorderAndDeleteWithOrWithoutMoveTo() throws Exception {
		Shop shop = shop();
		String base = "/api/v1/stores/" + shop.id() + "/categories";
		ObjectNode body = mapper.createObjectNode().put("name", "Gift sets").put("description", "Boxed");
		MvcResult created = send(post(base), shop.owner(), body).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.slug").value("gift-sets")).andExpect(jsonPath("$.data.productCount")
						.value(0)).andReturn();
		String newId = json(created).at("/data/id").asText();
		send(post(base), shop.owner(), body).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.slug").value("gift-sets-2"));
		ObjectNode clash = mapper.createObjectNode().put("name", "Whatever").put("slug", "gift-sets");
		send(post(base), shop.owner(), clash).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("SLUG_TAKEN"));
		send(post(base), shop.owner(), mapper.createObjectNode().put("name", "x")).andExpect(status().isBadRequest());
		send(put(base + "/" + newId), shop.owner(), mapper.createObjectNode().put("name", "Gift boxes")
				.put("visible", false)).andExpect(jsonPath("$.data.name").value("Gift boxes"))
				.andExpect(jsonPath("$.data.visible").value(false));

		MvcResult list = send(get(base), shop.owner(), null).andExpect(status().isOk()).andReturn();
		List<String> ids = new ArrayList<>();
		json(list).at("/data").forEach(c -> ids.add(c.get("id").asText()));
		List<String> reversed = new ArrayList<>(ids);
		java.util.Collections.reverse(reversed);
		ObjectNode order = mapper.createObjectNode();
		reversed.forEach(order.putArray("ids")::add);
		MvcResult reordered = send(patch(base + "/order"), shop.owner(), order).andExpect(status().isOk())
				.andReturn();
		assertThat(json(reordered).at("/data").findValuesAsText("id")).containsExactlyElementsOf(reversed);
		ObjectNode partial = mapper.createObjectNode();
		partial.putArray("ids").add(ids.get(0));
		send(patch(base + "/order"), shop.owner(), partial).andExpect(status().isBadRequest());

		// a category with products cannot be deleted without moveTo
		String inUse = shop.categoryIds().get(0);
		send(get(base + "/" + inUse), shop.owner(), null).andExpect(status().isOk());
		long count = json(send(get(base + "/" + inUse), shop.owner(), null).andReturn()).at("/data/productCount")
				.asLong();
		assertThat(count).isPositive();
		send(delete(base + "/" + inUse), shop.owner(), null).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CATEGORY_NOT_EMPTY"));
		send(delete(base + "/" + inUse + "?moveTo=" + inUse), shop.owner(), null)
				.andExpect(status().isBadRequest());
		send(delete(base + "/" + inUse + "?moveTo=000000000000000000000000"), shop.owner(), null)
				.andExpect(status().isBadRequest());
		String target = shop.categoryIds().get(1);
		long targetBefore = json(send(get(base + "/" + target), shop.owner(), null).andReturn())
				.at("/data/productCount").asLong();
		send(delete(base + "/" + inUse + "?moveTo=" + target), shop.owner(), null).andExpect(status().isNoContent());
		send(get(base + "/" + inUse), shop.owner(), null).andExpect(status().isNotFound());
		send(get(base + "/" + target), shop.owner(), null)
				.andExpect(jsonPath("$.data.productCount").value(targetBefore + count));
		// an empty category deletes straight away and positions stay contiguous
		send(delete(base + "/" + newId), shop.owner(), null).andExpect(status().isNoContent());
		MvcResult after = send(get(base), shop.owner(), null).andReturn();
		List<Integer> positions = new ArrayList<>();
		json(after).at("/data").forEach(c -> positions.add(c.get("position").asInt()));
		for (int i = 0; i < positions.size(); i++) {
			assertThat(positions.get(i)).isEqualTo(i);
		}
	}

	// ------------------------------------------------------------------ customers

	@Test
	void customersCrudSearchEraseAndExport() throws Exception {
		Shop shop = shop();
		String base = "/api/v1/stores/" + shop.id() + "/customers";
		ObjectNode body = mapper.createObjectNode().put("name", "Leila Ben Salah").put("email", "Leila@Example.com")
				.put("phone", "+216 20 123 456").put("marketingOptIn", true);
		body.putArray("tags").add("VIP");
		MvcResult created = send(post(base), shop.owner(), body).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.email").value("leila@example.com"))
				.andExpect(jsonPath("$.data.ordersCount").value(0)).andExpect(jsonPath("$.data.totalSpent")
						.value(0)).andExpect(jsonPath("$.data.tags[0]").value("vip")).andReturn();
		String id = json(created).at("/data/id").asText();
		send(post(base), shop.owner(), body).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EMAIL_TAKEN")).andExpect(jsonPath("$.errors[0].field")
						.value("email"));
		send(post(base), shop.owner(), mapper.createObjectNode().put("name", "A").put("email", "nope"))
				.andExpect(status().isBadRequest());
		send(patch(base + "/" + id), shop.owner(), mapper.createObjectNode().put("notes", "Prefers e-mail"))
				.andExpect(jsonPath("$.data.notes").value("Prefers e-mail"))
				.andExpect(jsonPath("$.data.name").value("Leila Ben Salah"));
		send(get(base + "?q=leila&marketing=true&tag=vip"), shop.owner(), null)
				.andExpect(jsonPath("$.data.total").value(1));
		send(get(base + "?q=nobody"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
		send(get(base + "?sort=-totalSpent"), shop.owner(), null).andExpect(status().isOk());
		send(get(base + "/" + id + "/orders"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
		MvcResult csv = send(get(base + "/export?format=csv"), shop.owner(), null).andExpect(status().isOk())
				.andReturn();
		assertThat(csv.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("leila@example.com");
		send(post(base + "/" + id + "/email"), shop.owner(), mapper.createObjectNode().put("subject", "Hi")
				.put("body", "Hello")).andExpect(status().isAccepted());

		Account manager = member(shop, StoreRole.MANAGER);
		send(delete(base + "/" + id), manager, null).andExpect(status().isForbidden());
		send(delete(base + "/" + id), shop.owner(), null).andExpect(status().isNoContent());
		send(get(base + "/" + id), shop.owner(), null).andExpect(status().isNotFound());
		send(get(base + "?q=leila"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
	}

	// ------------------------------------------------------------------ discounts

	@Test
	void discountRulesAndLifecycle() throws Exception {
		Shop shop = shop();
		String base = "/api/v1/stores/" + shop.id() + "/discounts";
		ObjectNode ok = mapper.createObjectNode().put("code", "spring-10").put("type", "percentage")
				.put("value", 10).put("minimum", 50).put("usageLimit", 0);
		MvcResult created = send(post(base), shop.owner(), ok).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.code").value("SPRING-10")).andExpect(jsonPath("$.data.usageLimit")
						.value(0)).andExpect(jsonPath("$.data.used").value(0))
				.andExpect(jsonPath("$.data.active").value(true)).andReturn();
		String id = json(created).at("/data/id").asText();
		send(post(base), shop.owner(), ok).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CODE_TAKEN"));
		record Case(String field, java.util.function.Consumer<ObjectNode> mutate) {
		}
		String past = java.time.Instant.now().minusSeconds(3600).toString();
		for (Case c : List.of(
				new Case("code", b -> b.put("code", "ab")),
				new Case("code", b -> b.put("code", "has space")),
				new Case("code", b -> b.put("code", "X".repeat(25))),
				new Case("type", b -> b.put("type", "bogo")),
				new Case("value", b -> b.put("value", 101)),
				new Case("value", b -> b.put("value", 0)),
				new Case("value", b -> b.put("type", "fixed").put("value", 0)),
				new Case("minimum", b -> b.put("minimum", -1)),
				new Case("usageLimit", b -> b.put("usageLimit", -1)),
				new Case("expiresAt", b -> b.put("expiresAt", past)))) {
			ObjectNode body = mapper.createObjectNode().put("code", unique("C").toUpperCase()).put("type",
					"percentage").put("value", 15);
			c.mutate().accept(body);
			MvcResult result = send(post(base), shop.owner(), body).andExpect(status().isBadRequest()).andReturn();
			assertThat(json(result).at("/errors").findValuesAsText("field")).contains(c.field());
		}
		ObjectNode shipping = mapper.createObjectNode().put("code", "SHIPFREE").put("type", "shipping")
				.put("value", 99);
		send(post(base), shop.owner(), shipping).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.value").value(0));
		send(patch(base + "/" + id + "/active"), shop.owner(), mapper.createObjectNode().put("active", false))
				.andExpect(jsonPath("$.data.active").value(false));
		send(patch(base + "/" + id + "/active"), shop.owner(), mapper.createObjectNode())
				.andExpect(status().isBadRequest());
		send(get(base + "?active=false"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(1));
		send(get(base + "?active=true&q=shipfree"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(1));
		send(get(base + "?expired=true"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
		ObjectNode update = mapper.createObjectNode().put("code", "SPRING-15").put("type", "fixed")
				.put("value", 5).put("usageLimit", 100);
		send(put(base + "/" + id), shop.owner(), update).andExpect(jsonPath("$.data.type").value("fixed"))
				.andExpect(jsonPath("$.data.usageLimit").value(100)).andExpect(jsonPath("$.data.code")
						.value("SPRING-15"));
		send(get(base + "/" + id + "/usage"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
		send(delete(base + "/" + id), shop.owner(), null).andExpect(status().isNoContent());
		send(get(base + "/" + id), shop.owner(), null).andExpect(status().isNotFound());
	}

	// ------------------------------------------------------------------ media

	@Test
	void uploadReencodesServesAndEnforcesLimits() throws Exception {
		Shop shop = shop();
		MvcResult uploaded = upload(shop, shop.owner(), "photo.png", "image/png", png(1200, 600))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.data.width").value(1200))
				.andExpect(jsonPath("$.data.variants.sm").isNotEmpty()).andReturn();
		JsonNode asset = json(uploaded).at("/data");
		String url = asset.get("variants").get("md").asText();
		assertThat(url).contains("/media/" + shop.id() + "/" + asset.get("id").asText() + "/md.");
		byte[] served = mockMvc.perform(get(url.substring(url.indexOf("/media/")))).andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("immutable")))
				.andReturn().getResponse().getContentAsByteArray();
		BufferedImage md = ImageIO.read(new java.io.ByteArrayInputStream(served));
		assertThat(md.getWidth()).isEqualTo(960);
		// responsive sizes: every step below the photo's width, then the photo itself; never an upscale
		assertThat(asset.at("/sizes").findValues("w").stream().map(JsonNode::asInt).toList())
				.containsExactly(320, 640, 960, 1200);
		assertThat(asset.at("/placeholder").asText()).startsWith("data:image/jpeg;base64,");
		assertThat(asset.at("/dominant").asText()).matches("#[0-9a-f]{6}");
		String w640 = asset.at("/sizes/1/url").asText();
		mockMvc.perform(get(w640.substring(w640.indexOf("/media/")))).andExpect(status().isOk());
		// the untouched original is kept, but is not a public file
		mockMvc.perform(get("/media/" + shop.id() + "/" + asset.get("id").asText() + "/orig.png"))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/media/" + shop.id() + "/" + asset.get("id").asText() + "/../../etc/passwd"))
				.andExpect(status().is4xxClientError());
		mockMvc.perform(get("/media/" + shop.id() + "/" + asset.get("id").asText() + "/huge.png"))
				.andExpect(status().isNotFound());

		// not an image, whatever the client claims
		upload(shop, shop.owner(), "evil.png", "image/png", "<html>hi</html>".getBytes(StandardCharsets.UTF_8))
				.andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA"));
		upload(shop, shop.owner(), "notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8))
				.andExpect(status().isUnsupportedMediaType());
		upload(shop, shop.owner(), "empty.png", "image/png", new byte[0]).andExpect(status().isBadRequest());
		upload(shop, shop.owner(), "huge.png", "image/png", new byte[5 * 1024 * 1024 + 1])
				.andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
		// pixels beyond 6000 px are refused
		upload(shop, shop.owner(), "wide.png", "image/png", png(6001, 4)).andExpect(status().isBadRequest());
		// cropSquare for logos
		MvcResult square = mockMvc.perform(multipart("/api/v1/media")
				.file(new MockMultipartFile("file", "logo.png", "image/png", png(300, 100)))
				.param("storeId", shop.id()).param("kind", "logo").param("cropSquare", "true")
				.header(HttpHeaders.AUTHORIZATION, bearer(shop.owner()))).andExpect(status().isCreated()).andReturn();
		assertThat(json(square).at("/data/width").asInt()).isEqualTo(100);
		assertThat(json(square).at("/data/height").asInt()).isEqualTo(100);
	}

	@Test
	void svgIsSanitisedAndDoctypesAreRefused() throws Exception {
		Shop shop = shop();
		String dirty = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"20\" onload=\"alert(1)\">"
				+ "<script>alert(1)</script><rect width=\"10\" height=\"10\" onclick=\"x()\"/>"
				+ "<a href=\"javascript:alert(1)\"><circle r=\"3\"/></a></svg>";
		MvcResult result = upload(shop, shop.owner(), "logo.svg", "image/svg+xml",
				dirty.getBytes(StandardCharsets.UTF_8)).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.mime").value("image/svg+xml")).andReturn();
		String url = json(result).at("/data/url").asText();
		MvcResult served = mockMvc.perform(get(url.substring(url.indexOf("/media/")))).andExpect(status().isOk())
				.andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("sandbox")))
				.andReturn();
		String svg = served.getResponse().getContentAsString(StandardCharsets.UTF_8);
		assertThat(svg).contains("<rect").doesNotContain("script").doesNotContain("onload")
				.doesNotContain("onclick").doesNotContain("javascript:");
		String xxe = "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
				+ "<svg xmlns=\"http://www.w3.org/2000/svg\"><text>&x;</text></svg>";
		upload(shop, shop.owner(), "xxe.svg", "image/svg+xml", xxe.getBytes(StandardCharsets.UTF_8))
				.andExpect(status().isUnsupportedMediaType());
	}

	@Test
	void mediaLibraryAltDeleteAndInUseGuard() throws Exception {
		Shop shop = shop();
		String assetId = json(upload(shop, shop.owner(), "a.png", "image/png", png(50, 50))
				.andExpect(status().isCreated()).andReturn()).at("/data/id").asText();
		String library = "/api/v1/stores/" + shop.id() + "/media";
		send(get(library + "?kind=product&q=a.png"), shop.owner(), null).andExpect(jsonPath("$.data.total")
				.value(1));
		send(get(library + "?kind=logo"), shop.owner(), null).andExpect(jsonPath("$.data.total").value(0));
		send(patch("/api/v1/media/" + assetId), shop.owner(), mapper.createObjectNode().put("alt", "A pixel"))
				.andExpect(jsonPath("$.data.alt").value("A pixel"));

		ObjectNode body = product(shop, "With Photo", unique("PH-"));
		body.putArray("images").addObject().put("assetId", assetId).put("alt", "front");
		MvcResult created = send(post(products(shop)), shop.owner(), body).andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.images[0].url").value(org.hamcrest.Matchers.containsString("/media/")))
				.andReturn();
		String productId = json(created).at("/data/id").asText();
		send(delete("/api/v1/media/" + assetId), shop.owner(), null).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ASSET_IN_USE"));
		send(delete("/api/v1/media/" + assetId + "?force=true"), shop.owner(), null)
				.andExpect(status().isNoContent());
		send(get(products(shop) + "/" + productId), shop.owner(), null)
				.andExpect(jsonPath("$.data.images.length()").value(0));
		send(patch("/api/v1/media/" + assetId), shop.owner(), mapper.createObjectNode().put("alt", "x"))
				.andExpect(status().isNotFound());
	}

	@Test
	void importFromUrlRefusesUnsafeAddresses() throws Exception {
		Shop shop = shop();
		for (String url : List.of("http://cdn.dummyjson.com/x.png", "https://evil.example.com/x.png",
				"https://127.0.0.1/x.png", "https://localhost/x.png", "https://user:pw@cdn.dummyjson.com/x.png",
				"https://cdn.dummyjson.com:8443/x.png", "file:///etc/passwd", "not a url")) {
			send(post("/api/v1/media/from-url"), shop.owner(), mapper.createObjectNode().put("storeId", shop.id())
					.put("url", url)).andExpect(status().isBadRequest());
		}
	}

	// ------------------------------------------------------------------ tenant isolation and roles

	@Test
	void anotherTenantGets404OnEveryResourceType() throws Exception {
		Shop a = shop();
		Shop b = shop();
		String productId = createProduct(a, "Secret Product", unique("IS-"));
		String categoryId = a.categoryIds().get(0);
		String customerId = json(send(post("/api/v1/stores/" + a.id() + "/customers"), a.owner(),
				mapper.createObjectNode().put("name", "Private Person").put("email", "p@example.com"))
				.andExpect(status().isCreated()).andReturn()).at("/data/id").asText();
		String discountId = json(send(post("/api/v1/stores/" + a.id() + "/discounts"), a.owner(),
				mapper.createObjectNode().put("code", "ISOLATED").put("type", "fixed").put("value", 5))
				.andExpect(status().isCreated()).andReturn()).at("/data/id").asText();
		String assetId = json(upload(a, a.owner(), "a.png", "image/png", png(20, 20))
				.andExpect(status().isCreated()).andReturn()).at("/data/id").asText();

		// B (owner of its own store) on A's store paths
		String store = "/api/v1/stores/" + a.id();
		List<MockHttpServletRequestBuilder> reads = List.of(get(store + "/products"),
				get(store + "/products/" + productId), get(store + "/products/tags"),
				get(store + "/products/" + productId + "/stock-history"), get(store + "/categories"),
				get(store + "/categories/" + categoryId), get(store + "/customers"),
				get(store + "/customers/" + customerId), get(store + "/customers/" + customerId + "/orders"),
				get(store + "/discounts"), get(store + "/discounts/" + discountId),
				get(store + "/discounts/" + discountId + "/usage"), get(store + "/media"));
		for (MockHttpServletRequestBuilder read : reads) {
			send(read, b.owner(), null).andExpect(status().isNotFound());
		}
		ObjectNode any = mapper.createObjectNode().put("name", "Hacked");
		send(post(store + "/products"), b.owner(), product(a, "Injected", "INJ-1")).andExpect(status().isNotFound());
		send(put(store + "/products/" + productId), b.owner(), product(a, "Injected", "INJ-1"))
				.andExpect(status().isNotFound());
		send(patch(store + "/products/" + productId), b.owner(), any).andExpect(status().isNotFound());
		send(delete(store + "/products/" + productId), b.owner(), null).andExpect(status().isNotFound());
		send(patch(store + "/products/" + productId + "/stock"), b.owner(), mapper.createObjectNode().put("set", 1))
				.andExpect(status().isNotFound());
		send(put(store + "/categories/" + categoryId), b.owner(), any).andExpect(status().isNotFound());
		send(delete(store + "/categories/" + categoryId), b.owner(), null).andExpect(status().isNotFound());
		send(patch(store + "/customers/" + customerId), b.owner(), any).andExpect(status().isNotFound());
		send(delete(store + "/customers/" + customerId), b.owner(), null).andExpect(status().isNotFound());
		send(patch(store + "/discounts/" + discountId + "/active"), b.owner(),
				mapper.createObjectNode().put("active", false)).andExpect(status().isNotFound());
		send(delete(store + "/discounts/" + discountId), b.owner(), null).andExpect(status().isNotFound());
		send(patch("/api/v1/media/" + assetId), b.owner(), mapper.createObjectNode().put("alt", "x"))
				.andExpect(status().isNotFound());
		send(delete("/api/v1/media/" + assetId), b.owner(), null).andExpect(status().isNotFound());
		upload(a, b.owner(), "x.png", "image/png", png(10, 10)).andExpect(status().isNotFound());

		// A's ids under B's own store resolve to nothing
		String mine = "/api/v1/stores/" + b.id();
		send(get(mine + "/products/" + productId), b.owner(), null).andExpect(status().isNotFound());
		send(get(mine + "/categories/" + categoryId), b.owner(), null).andExpect(status().isNotFound());
		send(get(mine + "/customers/" + customerId), b.owner(), null).andExpect(status().isNotFound());
		send(get(mine + "/discounts/" + discountId), b.owner(), null).andExpect(status().isNotFound());
		// a product cannot point at another tenant's category or image
		ObjectNode cross = product(b, "Cross", unique("X-"));
		cross.put("categoryId", categoryId);
		send(post(mine + "/products"), b.owner(), cross).andExpect(status().isBadRequest());
		ObjectNode crossImage = product(b, "Cross", unique("X-"));
		crossImage.putArray("images").addObject().put("assetId", assetId);
		send(post(mine + "/products"), b.owner(), crossImage).andExpect(status().isBadRequest());
		// no token at all
		mockMvc.perform(get(store + "/products")).andExpect(status().isUnauthorized());
		// A still sees its own data untouched
		send(get(store + "/products/" + productId), a.owner(), null).andExpect(jsonPath("$.data.title")
				.value("Secret Product"));
	}

	@Test
	void roleMatrixSupportReadsManagerWritesOwnerDeletesCustomers() throws Exception {
		Shop shop = shop();
		Account support = member(shop, StoreRole.SUPPORT);
		Account manager = member(shop, StoreRole.MANAGER);
		String productId = createProduct(shop, "Role Item", unique("R-"));
		String store = "/api/v1/stores/" + shop.id();

		for (String read : List.of("/products", "/products/" + productId, "/products/tags", "/categories",
				"/customers", "/discounts", "/products/" + productId + "/stock-history")) {
			send(get(store + read), support, null).andExpect(status().isOk());
		}
		// SUPPORT cannot write anything but stock
		send(post(store + "/products"), support, product(shop, "Nope", unique("N-"))).andExpect(status().isForbidden());
		send(put(store + "/products/" + productId), support, product(shop, "Nope", unique("N-")))
				.andExpect(status().isForbidden());
		send(patch(store + "/products/" + productId), support, mapper.createObjectNode().put("price", 1))
				.andExpect(status().isForbidden());
		send(delete(store + "/products/" + productId), support, null).andExpect(status().isForbidden());
		send(post(store + "/products/bulk"), support, mapper.createObjectNode()).andExpect(status().isForbidden());
		send(post(store + "/categories"), support, mapper.createObjectNode().put("name", "Nope"))
				.andExpect(status().isForbidden());
		send(post(store + "/customers"), support, mapper.createObjectNode().put("name", "Nope Person")
				.put("email", "n@example.com")).andExpect(status().isForbidden());
		send(post(store + "/discounts"), support, mapper.createObjectNode().put("code", "NOPE").put("type", "fixed")
				.put("value", 1)).andExpect(status().isForbidden());
		send(get(store + "/products/export"), support, null).andExpect(status().isForbidden());
		send(get(store + "/media"), support, null).andExpect(status().isForbidden());
		upload(shop, support, "a.png", "image/png", png(10, 10)).andExpect(status().isForbidden());
		send(patch(store + "/products/" + productId + "/stock"), support, mapper.createObjectNode().put("delta", 1))
				.andExpect(status().isOk());

		// MANAGER writes everywhere
		send(patch(store + "/products/" + productId), manager, mapper.createObjectNode().put("price", 2))
				.andExpect(status().isOk());
		send(post(store + "/categories"), manager, mapper.createObjectNode().put("name", "Manager cat"))
				.andExpect(status().isCreated());
		send(post(store + "/discounts"), manager, mapper.createObjectNode().put("code", "MGR10").put("type",
				"fixed").put("value", 1)).andExpect(status().isCreated());
		upload(shop, manager, "a.png", "image/png", png(10, 10)).andExpect(status().isCreated());
		send(delete(store + "/products/" + productId), manager, null).andExpect(status().isNoContent());
	}
}
