package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * Cache headers of the public GET routes (BACKEND-API.md section T): {@code public, max-age=60,
 * stale-while-revalidate=300} and a strong ETag over the payload, so a CDN or browser revalidates with
 * {@code If-None-Match} and gets a body-less 304 while nothing changed.
 */
@Component
public class PublicCache {
	static final String CACHE_CONTROL = "public, max-age=60, stale-while-revalidate=300";
	/**
	 * Merchant writes bump the store version (see StoreVersionFilter); orders do not, so stock shown in listings
	 * can lag by up to this long, like the 60 s browser and CDN cache already allows. Checkout and
	 * {@code /availability} always read live stock.
	 */
	private static final Duration TTL = Duration.ofSeconds(60);
	private static final Logger LOG = LoggerFactory.getLogger(PublicCache.class);
	private final ObjectMapper mapper;
	private final StringRedisTemplate redis;
	private final Map<String, CompletableFuture<String[]>> inflight = new ConcurrentHashMap<>();
	private final Map<String, CompletableFuture<?>> partsInflight = new ConcurrentHashMap<>();

	public PublicCache(ObjectMapper mapper, StringRedisTemplate redis) {
		this.mapper = mapper;
		this.redis = redis;
	}

	/**
	 * The same answer as {@link #respond}, but computed once per store version and URL and kept in Redis (body and
	 * ETag), so a repeat read costs two Redis lookups. Redis trouble falls back to computing the answer.
	 */
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public <T> ResponseEntity<ApiResponse<T>> cached(HttpServletRequest request, String storeId, Supplier<T> compute) {
		String key = null;
		try {
			String version = redis.opsForValue().get(versionKey(storeId));
			key = "pub:" + storeId + ":" + (version == null ? "0" : version) + ":" + request.getRequestURI() + "?"
					+ parameters(request);
			String hit = redis.opsForValue().get(key);
			if (hit != null) {
				int split = hit.indexOf('\n');
				return (ResponseEntity) answer(request, hit.substring(0, split), hit.substring(split + 1));
			}
		} catch (RuntimeException ex) {
			LOG.warn("public cache unavailable, computing: {}", ex.toString());
			key = null;
		}
		CompletableFuture<String[]> mine = new CompletableFuture<>();
		CompletableFuture<String[]> running = key == null ? null : inflight.putIfAbsent(key, mine);
		if (running != null) { // the same answer is being computed right now: wait for it instead of repeating it
			try {
				String[] shared = running.get(30, TimeUnit.SECONDS);
				return (ResponseEntity) answer(request, shared[0], shared[1]);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (ExecutionException | TimeoutException ex) {
				// the leader failed: compute it ourselves below
			}
		}
		try {
			T data = compute.get();
			String etag = etag(data);
			String body = mapper.writeValueAsString(ApiResponse.success("OK", data));
			if (key != null) {
				try {
					redis.opsForValue().set(key, etag + "\n" + body, TTL);
				} catch (RuntimeException ex) {
					LOG.warn("public cache write failed: {}", ex.toString());
				}
			}
			mine.complete(new String[] { etag, body });
			return (ResponseEntity) answer(request, etag, body);
		} catch (JsonProcessingException ex) {
			mine.completeExceptionally(ex);
			throw new IllegalStateException(ex);
		} catch (RuntimeException ex) {
			mine.completeExceptionally(ex);
			throw ex;
		} finally {
			if (key != null) {
				inflight.remove(key, mine);
			}
		}
	}

	/**
	 * Keeps an expensive building block (facets, per-category counts) for the current store version, so the many
	 * URLs that share it (every page, sort and price window of one listing) compute it once.
	 */
	public <T> T memo(String storeId, String part, TypeReference<T> type, Supplier<T> compute) {
		String key = null;
		try {
			String version = redis.opsForValue().get(versionKey(storeId));
			key = "pubpart:" + storeId + ":" + (version == null ? "0" : version) + ":" + part;
			String hit = redis.opsForValue().get(key);
			if (hit != null) {
				return mapper.readValue(hit, type);
			}
		} catch (RuntimeException | JsonProcessingException ex) {
			LOG.warn("public cache part unavailable, computing: {}", ex.toString());
			key = null;
		}
		CompletableFuture<Object> mine = new CompletableFuture<>();
		@SuppressWarnings("unchecked")
		CompletableFuture<Object> running = key == null ? null : (CompletableFuture<Object>) (CompletableFuture<?>) partsInflight
				.putIfAbsent(key, mine);
		if (running != null) {
			try {
				@SuppressWarnings("unchecked")
				T shared = (T) running.get(30, TimeUnit.SECONDS);
				return shared;
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (ExecutionException | TimeoutException ex) {
				// the leader failed: compute it ourselves below
			}
		}
		try {
			T value = compute.get();
			if (key != null) {
				try {
					redis.opsForValue().set(key, mapper.writeValueAsString(value), TTL);
				} catch (RuntimeException | JsonProcessingException ex) {
					LOG.warn("public cache part write failed: {}", ex.toString());
				}
			}
			mine.complete(value);
			return value;
		} catch (RuntimeException ex) {
			mine.completeExceptionally(ex);
			throw ex;
		} finally {
			if (key != null) {
				partsInflight.remove(key, mine);
			}
		}
	}

	/** A write changed public data of this store: older cache entries stop being read. */
	public void bump(String storeId) {
		try {
			redis.opsForValue().increment(versionKey(storeId));
		} catch (RuntimeException ex) {
			LOG.warn("public cache bump failed: {}", ex.toString());
		}
	}

	/** The parameters, sorted, so the same query spelled in another order shares one entry. */
	private static String parameters(HttpServletRequest request) {
		return new TreeMap<>(request.getParameterMap()).entrySet().stream()
				.map(e -> e.getKey() + "=" + String.join(",", e.getValue())).collect(Collectors.joining("&"));
	}

	private static String versionKey(String storeId) {
		return "pubver:" + storeId;
	}

	/** The body is already JSON text, so it goes out as a String with an explicit content type. */
	private ResponseEntity<String> answer(HttpServletRequest request, String etag, String body) {
		String sent = request.getHeader(HttpHeaders.IF_NONE_MATCH);
		if (sent != null && matches(sent, etag)) {
			return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag)
					.header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL).header(HttpHeaders.VARY, "X-Store-Domain").build();
		}
		return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL).header(HttpHeaders.VARY, "X-Store-Domain")
				.contentType(MediaType.APPLICATION_JSON).body(body);
	}

	public <T> ResponseEntity<ApiResponse<T>> respond(HttpServletRequest request, T data) {
		String etag = etag(data);
		String sent = request.getHeader(HttpHeaders.IF_NONE_MATCH);
		if (sent != null && matches(sent, etag)) {
			return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag)
					.header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL).header(HttpHeaders.VARY, "X-Store-Domain").build();
		}
		return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL).header(HttpHeaders.VARY, "X-Store-Domain")
				.body(ApiResponse.success("OK", data));
	}

	private static boolean matches(String header, String etag) {
		for (String candidate : header.split(",")) {
			String value = candidate.trim();
			if (value.equals("*") || value.equals(etag) || value.equals("W/" + etag) || ("W/" + value).equals(etag)) {
				return true;
			}
		}
		return false;
	}

	private String etag(Object data) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(data)
					.getBytes(StandardCharsets.UTF_8));
			// weak on purpose: Tomcat refuses to gzip a response that carries a strong ETag
			return "W/\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 22) + "\"";
		} catch (JsonProcessingException | NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
