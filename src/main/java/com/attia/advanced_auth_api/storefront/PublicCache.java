package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
	private final ObjectMapper mapper;

	public PublicCache(ObjectMapper mapper) {
		this.mapper = mapper;
	}

	public <T> ResponseEntity<ApiResponse<T>> respond(HttpServletRequest request, T data) {
		String etag = etag(data);
		String sent = request.getHeader(HttpHeaders.IF_NONE_MATCH);
		if (sent != null && matches(sent, etag)) {
			return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag)
					.header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL).build();
		}
		return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
				.body(ApiResponse.success("OK", data));
	}

	private static boolean matches(String header, String etag) {
		for (String candidate : header.split(",")) {
			String value = candidate.trim();
			if (value.equals("*") || value.equals(etag) || value.equals("W/" + etag)) {
				return true;
			}
		}
		return false;
	}

	private String etag(Object data) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(data)
					.getBytes(StandardCharsets.UTF_8));
			return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 22) + "\"";
		} catch (JsonProcessingException | NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
