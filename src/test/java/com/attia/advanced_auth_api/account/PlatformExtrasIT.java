package com.attia.advanced_auth_api.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** The 16 spec endpoints that were missing: F-06/08/11/12, J-02/03/05, Q-10/11, T-04/06/32, R-22, D-04, E-04/06. */
class PlatformExtrasIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;

	private String createStore(Account owner, String businessType) throws Exception {
		ObjectNode body = mapper.createObjectNode();
		ObjectNode identity = body.putObject("identity");
		identity.put("name", "Atelier " + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
		identity.put("slogan", "Rare botanicals");
		identity.put("description", "An independent studio.");
		identity.put("logoMode", "generated-monogram");
		identity.put("businessType", businessType);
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
		long seed = Math.abs(UUID.randomUUID().getLeastSignificantBits() % 9000) + 1000;
		body.set("design", mapper.valueToTree(presets.createDefaultDesign(businessType, "en", seed)));
		body.put("productCount", 8);
		MvcResult created = mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant")
				.header(HttpHeaders.AUTHORIZATION, bearer(owner)).header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
				.andExpect(status().isAccepted()).andReturn();
		return json(created).at("/data/store/id").asText();
	}

	private JsonNode getJson(String url, Account a) throws Exception {
		return json(mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, bearer(a))).andExpect(status().isOk())
				.andReturn());
	}

	// ------------------------------------------------------------------ Q-10, Q-11, E-04, E-06, F-11

	@Test
	void sectionsThemeModePaletteAndSimilarity() throws Exception {
		Account owner = registerAndLogin();
		String a = createStore(owner, "perfume-beauty");
		String b = createStore(owner, "electronics");
		String design = "/api/v1/stores/" + a + "/design";
		JsonNode published = getJson(design, owner).at("/data/published/config");
		ArrayNode sections = (ArrayNode) published.get("sections").deepCopy();
		// move the first section to the end and switch one off
		JsonNode first = sections.remove(0);
		sections.add(first);
		((ObjectNode) sections.get(2)).put("enabled", false);
		mockMvc.perform(put(design + "/sections").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(sections))).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.version").exists());
		JsonNode after = getJson(design, owner).at("/data/published/config/sections");
		assertThat(after.get(after.size() - 1).get("id").asText()).isEqualTo(first.get("id").asText());
		assertThat(after.get(2).get("enabled").asBoolean()).isFalse();
		// a list that misses a section is refused
		ArrayNode broken = (ArrayNode) sections.deepCopy();
		broken.remove(0);
		mockMvc.perform(put(design + "/sections").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(broken))).andExpect(
						status().isBadRequest());

		mockMvc.perform(patch(design + "/theme-mode").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"darkMode\":\"both\"}")).andExpect(status().isOk());
		assertThat(getJson(design, owner).at("/data/published/config/darkMode").asText()).isEqualTo("both");
		mockMvc.perform(patch(design + "/theme-mode").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"darkMode\":\"purple\"}")).andExpect(status().isBadRequest());
		Account stranger = registerAndLogin();
		mockMvc.perform(patch(design + "/theme-mode").header(HttpHeaders.AUTHORIZATION, bearer(stranger))
				.contentType(MediaType.APPLICATION_JSON).content("{\"darkMode\":\"dark\"}")).andExpect(
						status().isNotFound());

		// E-04
		MvcResult derived = mockMvc.perform(post("/api/v1/design/derive-palette").header(HttpHeaders.AUTHORIZATION,
				bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("{\"color\":\"#a99cf4\"}")).andExpect(
						status().isOk()).andExpect(jsonPath("$.data.palette.primary").exists()).andReturn();
		JsonNode palette = json(derived).at("/data/palette");
		assertThat(palette.size()).isEqualTo(13);
		mockMvc.perform(post("/api/v1/design/derive-palette").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"color\":\"nope\"}")).andExpect(
						status().isBadRequest());

		// E-06 and F-11
		JsonNode similar = getJson("/api/v1/design/similar?storeId=" + a, owner).at("/data");
		assertThat(similar.size()).isEqualTo(1);
		assertThat(similar.get(0).get("similarity").asInt() + similar.get(0).get("difference").asInt())
				.isEqualTo(100);
		MvcResult compared = mockMvc.perform(post("/api/v1/stores/compare").header(HttpHeaders.AUTHORIZATION, bearer(
				owner)).contentType(MediaType.APPLICATION_JSON).content("{\"storeIds\":[\"" + a + "\",\"" + b
						+ "\"]}")).andExpect(status().isOk()).andReturn();
		JsonNode c = json(compared).at("/data");
		assertThat(c.get("stores").size()).isEqualTo(2);
		assertThat(c.get("factors").size()).isGreaterThan(5);
		mockMvc.perform(post("/api/v1/stores/compare").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"storeIds\":[\"" + a + "\"]}")).andExpect(
						status().isBadRequest());
		mockMvc.perform(post("/api/v1/stores/compare").header(HttpHeaders.AUTHORIZATION, bearer(stranger)).contentType(
				MediaType.APPLICATION_JSON).content("{\"storeIds\":[\"" + a + "\",\"" + b + "\"]}")).andExpect(
						status().isNotFound());
	}

	// ------------------------------------------------------------------ F-06, F-08, F-12

	@Test
	void duplicateRestoreAndThumbnail() throws Exception {
		Account owner = registerAndLogin();
		String id = createStore(owner, "perfume-beauty");
		// F-06 design -> a wizard draft
		mockMvc.perform(post("/api/v1/stores/" + id + "/duplicate").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"design\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.draftSaved").value(true));
		JsonNode draft = getJson("/api/v1/drafts/current", owner).at("/data");
		assertThat(draft.at("/design/palette/primary").asText()).startsWith("#");
		// F-06 store -> a new store with the catalogue, needs a new domain
		mockMvc.perform(post("/api/v1/stores/" + id + "/duplicate").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"store\"}")).andExpect(
						status().isBadRequest());
		String newDomain = "copy" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ".com";
		MvcResult copy = mockMvc.perform(post("/api/v1/stores/" + id + "/duplicate").header(HttpHeaders.AUTHORIZATION,
				bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"store\",\"name\":\"Copy "
						+ "Shop\",\"domain\":{\"name\":\"" + newDomain + "\",\"mode\":\"bought-elsewhere\","
						+ "\"registrar\":\"Cloudflare\"}}")).andExpect(status().isCreated()).andReturn();
		String copyId = json(copy).at("/data/storeId").asText();
		assertThat(json(copy).at("/data/productsCopied").asInt()).isEqualTo(8);
		assertThat(getJson("/api/v1/stores/" + copyId + "/products", owner).at("/data/total").asInt()).isEqualTo(8);
		Account stranger = registerAndLogin();
		mockMvc.perform(post("/api/v1/stores/" + id + "/duplicate").header(HttpHeaders.AUTHORIZATION, bearer(stranger))
				.contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"design\"}")).andExpect(
						status().isNotFound());

		// F-12
		byte[] png = mockMvc.perform(get("/api/v1/stores/" + id + "/thumbnail").header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
		assertThat(png.length).isGreaterThan(1000);
		assertThat(png[1]).isEqualTo((byte) 'P');
		mockMvc.perform(get("/api/v1/stores/" + id + "/thumbnail").header(HttpHeaders.AUTHORIZATION, bearer(
				stranger))).andExpect(status().isNotFound());

		// F-08: delete, then restore inside the window
		String name = getJson("/api/v1/stores/" + id, owner).at("/data/identity/name").asText();
		mockMvc.perform(delete("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"confirmName\":\"" + name + "\",\"password\":\"" + PASSWORD
						+ "\"}")).andExpect(status().isNoContent());
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(
				status().isNotFound());
		assertThat(getJson("/api/v1/stores/deleted", owner).at("/data/0/id").asText()).isEqualTo(id);
		assertThat(getJson("/api/v1/stores/deleted", stranger).at("/data").size()).isEqualTo(0);
		mockMvc.perform(post("/api/v1/stores/" + id + "/restore").header(HttpHeaders.AUTHORIZATION, bearer(stranger)))
				.andExpect(status().isNotFound());
		mockMvc.perform(post("/api/v1/stores/" + id + "/restore").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("live"));
		mockMvc.perform(get("/api/v1/stores/" + id).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(
				status().isOk());
		// restoring a live store is a conflict
		mockMvc.perform(post("/api/v1/stores/" + id + "/restore").header(HttpHeaders.AUTHORIZATION, bearer(owner)))
				.andExpect(status().isConflict());
	}

	// ------------------------------------------------------------------ J-02, J-03, J-05

	private static byte[] png() throws Exception {
		BufferedImage img = new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB);
		for (int x = 0; x < 40; x++) {
			for (int y = 0; y < 40; y++) {
				img.setRGB(x, y, new Color(200, 40, 40).getRGB());
			}
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(img, "png", out);
		return out.toByteArray();
	}

	@Test
	void presignedUploadConfirmAndPublicMetadata() throws Exception {
		Account owner = registerAndLogin();
		String store = createStore(owner, "perfume-beauty");
		byte[] bytes = png();
		String body = mapper.writeValueAsString(Map.of("storeId", store, "filename", "logo.png", "mime", "image/png",
				"bytes", bytes.length, "kind", "logo"));
		MvcResult presigned = mockMvc.perform(post("/api/v1/media/presign").header(HttpHeaders.AUTHORIZATION, bearer(
				owner)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
		String assetId = json(presigned).at("/data/assetId").asText();
		String uploadUrl = json(presigned).at("/data/uploadUrl").asText();
		String pathAndQuery = uploadUrl.substring(uploadUrl.indexOf("/api/"));
		// nothing uploaded yet
		mockMvc.perform(post("/api/v1/media/" + assetId + "/confirm").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"storeId\":\"" + store + "\"}")).andExpect(
						status().isConflict());
		// a tampered url is refused; the signed one works without any sign-in
		mockMvc.perform(put(pathAndQuery + "x").contentType("image/png").content(bytes)).andExpect(
				status().isForbidden());
		mockMvc.perform(put(pathAndQuery).contentType("image/png").content(bytes)).andExpect(status()
				.isNoContent());
		MvcResult confirmed = mockMvc.perform(post("/api/v1/media/" + assetId + "/confirm").header(
				HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(MediaType.APPLICATION_JSON).content(
						"{\"storeId\":\"" + store + "\",\"alt\":\"Logo\"}")).andExpect(status().isCreated())
				.andReturn();
		assertThat(json(confirmed).at("/data/id").asText()).isEqualTo(assetId);
		assertThat(json(confirmed).at("/data/width").asInt()).isEqualTo(40);
		// J-05: public while the store is live
		mockMvc.perform(get("/api/v1/media/" + assetId)).andExpect(status().isOk()).andExpect(jsonPath(
				"$.data.alt").value("Logo"));
		// wrong mime, and a stranger cannot presign
		mockMvc.perform(post("/api/v1/media/presign").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content(body.replace("image/png", "text/html"))).andExpect(
						status().isUnsupportedMediaType());
		Account stranger = registerAndLogin();
		mockMvc.perform(post("/api/v1/media/presign").header(HttpHeaders.AUTHORIZATION, bearer(stranger))
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
		// E-04 from the uploaded logo
		mockMvc.perform(post("/api/v1/design/derive-palette").header(HttpHeaders.AUTHORIZATION, bearer(owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"logoAssetId\":\"" + assetId + "\"}")).andExpect(
						status().isOk()).andExpect(jsonPath("$.data.source").value("logo"));
	}

	// ------------------------------------------------------------------ T-04, T-06, T-32, R-22, D-04

	@Test
	void storefrontStringsManifestMagicLinkPasswordAndDraftHistory() throws Exception {
		Account owner = registerAndLogin();
		String store = createStore(owner, "perfume-beauty");
		String pub = "/api/v1/public/stores/" + store;
		// T-04
		mockMvc.perform(get(pub + "/strings?lang=fr")).andExpect(status().isOk()).andExpect(jsonPath(
				"$.data.strings").isEmpty());
		mockMvc.perform(put("/api/v1/stores/" + store + "/strings/fr").header(HttpHeaders.AUTHORIZATION, bearer(
				owner)).contentType(MediaType.APPLICATION_JSON).content("{\"addToCart\":\"Ajouter\"}")).andExpect(
						status().isOk());
		mockMvc.perform(get(pub + "/strings?lang=fr")).andExpect(jsonPath("$.data.strings.addToCart").value(
				"Ajouter"));
		mockMvc.perform(get(pub + "/strings?lang=zz")).andExpect(status().isBadRequest());
		mockMvc.perform(put("/api/v1/stores/" + store + "/strings/fr").header(HttpHeaders.AUTHORIZATION, bearer(
				owner)).contentType(MediaType.APPLICATION_JSON).content("{\"bad key\":\"x\"}")).andExpect(
						status().isBadRequest());
		// T-06
		mockMvc.perform(get(pub + "/manifest.webmanifest")).andExpect(status().isOk()).andExpect(jsonPath(
				"$.display").value("standalone")).andExpect(jsonPath("$.theme_color").exists());

		// T-32: place an order, then open it with the signed link of the confirmation
		JsonNode products = json(mockMvc.perform(get(pub + "/products?pageSize=1")).andExpect(status().isOk())
				.andReturn());
		String productId = products.at("/data/items/0/id").asText();
		ObjectNode order = mapper.createObjectNode();
		order.put("name", "Sam Buyer").put("email", "sam@example.com").put("phone", "+33 1 84 80 20 20")
				.put("address", "1 Rue Test").put("city", "Paris").put("postalCode", "75001")
				.put("payment", "Cash on delivery").put("delivery", "standard").put("acceptTerms", true);
		order.putArray("lines").addObject().put("productId", productId).put("quantity", 1).putObject("selections");
		MvcResult placed = mockMvc.perform(post(pub + "/orders").header("Idempotency-Key", UUID.randomUUID()
				.toString()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(order)))
				.andExpect(status().isCreated()).andReturn();
		String tracking = json(placed).at("/data/trackingUrl").asText();
		assertThat(tracking).contains("?token=");
		String token = tracking.substring(tracking.indexOf("token=") + 6);
		mockMvc.perform(get(pub + "/orders/lookup?token=" + token)).andExpect(status().isOk()).andExpect(jsonPath(
				"$.data.number").value(json(placed).at("/data/number").asText())).andExpect(jsonPath(
						"$.data.internalNote").doesNotExist());
		mockMvc.perform(get(pub + "/orders/lookup?token=" + token + "x")).andExpect(status().isNotFound());
		String other = createStore(registerAndLogin(), "perfume-beauty");
		mockMvc.perform(get("/api/v1/public/stores/" + other + "/orders/lookup?token=" + token)).andExpect(
				status().isNotFound());

		// R-22
		String change = mapper.writeValueAsString(Map.of("currentPassword", PASSWORD, "newPassword", "Bb2!bbbbbb"));
		mockMvc.perform(post("/api/v1/stores/" + store + "/security/change-password").header(HttpHeaders.AUTHORIZATION,
				bearer(owner)).contentType(MediaType.APPLICATION_JSON).content(change.replace(PASSWORD,
						"Wrong-pass-1!"))).andExpect(status().is4xxClientError());
		mockMvc.perform(post("/api/v1/stores/" + store + "/security/change-password").header(HttpHeaders.AUTHORIZATION,
				bearer(owner)).contentType(MediaType.APPLICATION_JSON).content(change)).andExpect(
						status().isNoContent());
		assertThat(login(owner.email(), "Bb2!bbbbbb")).isNotNull();
		Account stranger = registerAndLogin();
		mockMvc.perform(post("/api/v1/stores/" + store + "/security/change-password").header(HttpHeaders.AUTHORIZATION,
				bearer(stranger)).contentType(MediaType.APPLICATION_JSON).content(change)).andExpect(
						status().isNotFound());

		// D-04
		Account writer = registerAndLogin();
		for (String name : new String[] {"First", "Second", "Third"}) {
			mockMvc.perform(put("/api/v1/drafts/current").header(HttpHeaders.AUTHORIZATION, bearer(writer))
					.contentType(MediaType.APPLICATION_JSON).content("{\"identity\":{\"name\":\"" + name
							+ "\"},\"step\":1}")).andExpect(status().isNoContent());
		}
		JsonNode history = getJson("/api/v1/drafts/current/history", writer).at("/data");
		assertThat(history.size()).isEqualTo(2);
		assertThat(history.get(0).get("name").asText()).isEqualTo("Second");
		String oldest = history.get(1).get("id").asText();
		mockMvc.perform(post("/api/v1/drafts/current/history/" + oldest + "/restore").header(
				HttpHeaders.AUTHORIZATION, bearer(writer))).andExpect(status().isOk()).andExpect(jsonPath(
						"$.data.identity.name").value("First"));
		assertThat(getJson("/api/v1/drafts/current", writer).at("/data/identity/name").asText()).isEqualTo("First");
		mockMvc.perform(post("/api/v1/drafts/current/history/000000000000000000000000/restore").header(
				HttpHeaders.AUTHORIZATION, bearer(writer))).andExpect(status().isNotFound());
	}

	@Test
	void quickPublishClearsADraftThatHasNothingElseInIt() throws Exception {
		Account owner = registerAndLogin();
		String a = createStore(owner, "electronics");
		String design = "/api/v1/stores/" + a + "/design";
		ObjectNode config = (ObjectNode) getJson(design, owner).at("/data/published/config").deepCopy();
		// the editor autosaves a draft equal to the live design (it only changed the theme mode)
		config.put("darkMode", "dark");
		mockMvc.perform(put(design + "/draft").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(config))).andExpect(
						status().isNoContent());
		mockMvc.perform(patch(design + "/theme-mode").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"darkMode\":\"dark\"}")).andExpect(status().isOk());
		JsonNode state = getJson(design, owner);
		assertThat(state.at("/data/published/config/darkMode").asText()).isEqualTo("dark");
		assertThat(state.at("/data/draft").isNull()).as("no leftover draft").isTrue();

		// with another unpublished edit in the draft, the draft stays and follows the change
		config.put("darkMode", "dark");
		((ObjectNode) config.get("content")).put("heroTitle", "Unpublished headline");
		mockMvc.perform(put(design + "/draft").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(config))).andExpect(
						status().isNoContent());
		mockMvc.perform(patch(design + "/theme-mode").header(HttpHeaders.AUTHORIZATION, bearer(owner)).contentType(
				MediaType.APPLICATION_JSON).content("{\"darkMode\":\"light\"}")).andExpect(status().isOk());
		JsonNode kept = getJson(design, owner);
		assertThat(kept.at("/data/draft/config/darkMode").asText()).isEqualTo("light");
		assertThat(kept.at("/data/draft/config/content/heroTitle").asText()).isEqualTo("Unpublished headline");
	}
}
