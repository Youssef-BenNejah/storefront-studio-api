package com.attia.advanced_auth_api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Boots the whole application against throw-away MongoDB and Redis containers (Testcontainers). Never touches the
 * database configured in {@code .env}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {
	protected static final String PASSWORD = "Aa1!aaaa";
	private static final MongoDBContainer MONGO = new MongoDBContainer(DockerImageName.parse("mongo:7"));
	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
			.withExposedPorts(6379);
	private static final String PRIVATE_KEY;
	private static final String PUBLIC_KEY;
	private static final AtomicInteger IPS = new AtomicInteger(10);
	private static final String MEDIA_DIR = System.getProperty("java.io.tmpdir") + "/storefront-media-it-"
			+ UUID.randomUUID();

	static {
		MONGO.start();
		REDIS.start();
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			KeyPair pair = generator.generateKeyPair();
			PRIVATE_KEY = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
			PUBLIC_KEY = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("store_it"));
		registry.add("spring.data.mongodb.database", () -> "store_it");
		registry.add("spring.data.redis.host", REDIS::getHost);
		registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
		registry.add("spring.data.redis.password", () -> "");
		registry.add("jwt.private-key", () -> PRIVATE_KEY);
		registry.add("jwt.public-key", () -> PUBLIC_KEY);
		registry.add("security.bcrypt-strength", () -> "4");
		registry.add("security.allowed-origins", () -> "http://localhost:8081");
		registry.add("media.dir", () -> MEDIA_DIR);
		registry.add("app.env", () -> "dev");
		registry.add("app.port", () -> "0");
		registry.add("server.port", () -> "0");
	}

	@Autowired
	protected MockMvc mockMvc;
	@Autowired
	protected ObjectMapper mapper;

	/** A fresh client address per call so the per-IP rate limits of the auth routes never interfere. */
	protected static String freshIp() {
		return "10.77." + (IPS.incrementAndGet() / 250) + "." + (IPS.get() % 250);
	}

	protected record Account(String id, String email, String token) {
	}

	protected Account registerAndLogin() throws Exception {
		return registerAndLogin("user-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");
	}

	protected Account registerAndLogin(String email) throws Exception {
		String body = mapper.writeValueAsString(java.util.Map.of("email", email, "password", PASSWORD,
				"fullName", "Test User"));
		MvcResult registered = mockMvc.perform(post("/api/v1/auth/register").header("X-Forwarded-For", freshIp())
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
		String id = json(registered).at("/data/id").asText();
		return new Account(id, email, login(email, PASSWORD));
	}

	protected String login(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login").header("X-Forwarded-For", freshIp())
				.contentType(MediaType.APPLICATION_JSON)
				.content(mapper.writeValueAsString(java.util.Map.of("email", email, "password", password))))
				.andExpect(status().isOk()).andReturn();
		return json(result).at("/data/accessToken").asText();
	}

	protected JsonNode json(MvcResult result) throws Exception {
		return mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
	}

	protected static String bearer(Account account) {
		return "Bearer " + account.token();
	}
}
