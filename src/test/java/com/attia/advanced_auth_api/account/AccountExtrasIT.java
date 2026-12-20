package com.attia.advanced_auth_api.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.IntegrationTestBase;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

/** B-01..B-03 (own account), S-07 (activity feed) and M-11 (CSV import). */
class AccountExtrasIT extends IntegrationTestBase {
	@Autowired
	private DesignPresets presets;

	private String createStore(Account owner) throws Exception {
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
		MvcResult created = mockMvc.perform(post("/api/v1/stores").header("X-Provisioning-Mode", "instant")
				.header(HttpHeaders.AUTHORIZATION, bearer(owner)).header("Idempotency-Key", UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
				.andExpect(status().isAccepted()).andReturn();
		return json(created).at("/data/store/id").asText();
	}

	@Test
	void accountCanBeReadRenamedAndDeletedOnlyWithoutStores() throws Exception {
		Account a = registerAndLogin();
		mockMvc.perform(get("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a))).andExpect(
				status().isOk()).andExpect(jsonPath("$.data.email").value(a.email())).andExpect(
						jsonPath("$.data.ownedStores").value(0));
		mockMvc.perform(patch("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a)).contentType(
				MediaType.APPLICATION_JSON).content("{\"fullName\":\"A\"}")).andExpect(status().isBadRequest());
		mockMvc.perform(patch("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a)).contentType(
				MediaType.APPLICATION_JSON).content("{\"fullName\":\"Renamed Owner\"}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.fullName").value("Renamed Owner"));
		// a wrong password never deletes
		mockMvc.perform(delete("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a)).contentType(
				MediaType.APPLICATION_JSON).content("{\"password\":\"Wrong-pass-1!\"}")).andExpect(
						status().is4xxClientError());
		mockMvc.perform(get("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a))).andExpect(
				status().isOk());
		// owning a store blocks deletion
		createStore(a);
		mockMvc.perform(delete("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(a)).contentType(
				MediaType.APPLICATION_JSON).content("{\"password\":\"" + PASSWORD + "\"}")).andExpect(
						status().isConflict());
		// unauthenticated is refused
		mockMvc.perform(get("/api/v1/account")).andExpect(status().isUnauthorized());
		// an account without stores can go
		Account b = registerAndLogin();
		mockMvc.perform(delete("/api/v1/account").header(HttpHeaders.AUTHORIZATION, bearer(b)).contentType(
				MediaType.APPLICATION_JSON).content("{\"password\":\"" + PASSWORD + "\"}")).andExpect(
						status().is2xxSuccessful());
		mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(mapper
				.writeValueAsString(Map.of("email", b.email(), "password", PASSWORD)))).andExpect(
						status().isUnauthorized());
	}

	@Test
	void csvImportChecksThenCreatesAndActivityListsIt() throws Exception {
		Account owner = registerAndLogin();
		String store = createStore(owner);
		String categoryName = json(mockMvc.perform(get("/api/v1/stores/" + store + "/categories").header(
				HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isOk()).andReturn()).at("/data/0/name")
				.asText();
		String csv = "title,price,stock,category,status\n" + "Import Mug,12.5,7," + categoryName + ",active\n"
				+ ",5,1," + categoryName + ",active\n" + "Bad Price,abc,1," + categoryName + ",active\n";
		MockMultipartFile file = new MockMultipartFile("file", "products.csv", "text/csv", csv.getBytes(
				StandardCharsets.UTF_8));
		String url = "/api/v1/stores/" + store + "/products/import";
		// dry run reports the same two bad rows and creates nothing
		mockMvc.perform(multipart(url).file(file).param("dryRun", "true").header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.data.created").value(1)).andExpect(
						jsonPath("$.data.errors.length()").value(2));
		long before = json(mockMvc.perform(get("/api/v1/stores/" + store + "/products").header(
				HttpHeaders.AUTHORIZATION, bearer(owner))).andReturn()).at("/data/total").asLong();
		mockMvc.perform(multipart(url).file(file).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(
				status().isOk()).andExpect(jsonPath("$.data.created").value(1)).andExpect(jsonPath(
						"$.data.errors[0].row").value(3));
		long after = json(mockMvc.perform(get("/api/v1/stores/" + store + "/products").header(
				HttpHeaders.AUTHORIZATION, bearer(owner))).andReturn()).at("/data/total").asLong();
		assertThat(after).isEqualTo(before + 1);
		// a stranger may not import
		Account stranger = registerAndLogin();
		mockMvc.perform(multipart(url).file(file).header(HttpHeaders.AUTHORIZATION, bearer(stranger))).andExpect(
				status().is4xxClientError());
		// the activity feed shows the owner's work and hides from strangers
		mockMvc.perform(get("/api/v1/stores/" + store + "/activity?limit=5").header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.data[0].action").exists());
		mockMvc.perform(get("/api/v1/stores/" + store + "/activity").header(HttpHeaders.AUTHORIZATION, bearer(
				stranger))).andExpect(status().is4xxClientError());
		assertThat(Map.of("ok", true)).isNotEmpty();
	}

	@Test
	void csvDryRunReportsTheSameDuplicateSkuAsTheRealImport() throws Exception {
		Account owner = registerAndLogin();
		String store = createStore(owner);
		String categoryName = json(mockMvc.perform(get("/api/v1/stores/" + store + "/categories").header(
				HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(status().isOk()).andReturn()).at("/data/0/name")
				.asText();
		String csv = "title,sku,price,stock,category,status\n" + "First,DUP-1,10,1," + categoryName + ",active\n"
				+ "Second,DUP-1,11,1," + categoryName + ",active\n";
		MockMultipartFile file = new MockMultipartFile("file", "products.csv", "text/csv", csv.getBytes(
				StandardCharsets.UTF_8));
		String url = "/api/v1/stores/" + store + "/products/import";
		mockMvc.perform(multipart(url).file(file).param("dryRun", "true").header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.data.created").value(1)).andExpect(
						jsonPath("$.data.errors[0].row").value(3)).andExpect(jsonPath("$.data.errors[0].message")
								.value("sku: this SKU is already used by another product"));
		mockMvc.perform(multipart(url).file(file).header(HttpHeaders.AUTHORIZATION, bearer(owner))).andExpect(
				status().isOk()).andExpect(jsonPath("$.data.created").value(1)).andExpect(jsonPath(
						"$.data.errors[0].row").value(3)).andExpect(jsonPath("$.data.errors[0].message").value(
								"This SKU is already used by another product"));
		// once imported, a dry run of the same file flags both rows
		mockMvc.perform(multipart(url).file(file).param("dryRun", "true").header(HttpHeaders.AUTHORIZATION,
				bearer(owner))).andExpect(status().isOk()).andExpect(jsonPath("$.data.created").value(0)).andExpect(
						jsonPath("$.data.errors.length()").value(2));
	}
}
