package com.attia.advanced_auth_api.filter;

import com.attia.advanced_auth_api.config.RateLimitRule;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.ProblemSupport;
import com.attia.advanced_auth_api.service.RateLimitService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Applies the {@link RateLimitRule}s of BACKEND-API.md §9.1 that exist so far. */
@Component
public class RateLimitingFilter extends OncePerRequestFilter {
	static final List<RateLimitRule> RULES = List.of(
			new RateLimitRule("login", "/api/v1/auth/login", 5, Duration.ofMinutes(1), false),
			new RateLimitRule("register", "/api/v1/auth/register", 5, Duration.ofHours(1), false),
			new RateLimitRule("forgot", "/api/v1/auth/forgot-password", 3, Duration.ofHours(1), true));
	private static final int MAX_BODY_BYTES = 16 * 1024;

	private final RateLimitService rateLimitService;
	private final ObjectMapper objectMapper = new ObjectMapper();

	public RateLimitingFilter(RateLimitService rateLimitService) {
		this.rateLimitService = rateLimitService;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return findRule(request).isEmpty();
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		RateLimitRule rule = findRule(request).orElseThrow();
		HttpServletRequest effective = request;
		String subject = resolveClientIp(request);
		if (rule.byEmail()) {
			CachedBodyRequest cached = new CachedBodyRequest(request);
			subject = subject + "|" + extractEmail(cached.body());
			effective = cached;
		}
		OptionalLong retryAfter = rateLimitService.tryConsume(rule, subject);
		if (retryAfter.isPresent()) {
			ProblemSupport.write(request, response, 429, ErrorCode.RATE_LIMITED, "Too many requests", retryAfter.getAsLong());
			return;
		}
		filterChain.doFilter(effective, response);
	}

	private Optional<RateLimitRule> findRule(HttpServletRequest request) {
		if (!HttpMethod.POST.matches(request.getMethod())) {
			return Optional.empty();
		}
		String path = request.getRequestURI();
		return RULES.stream().filter(rule -> rule.path().equals(path)).findFirst();
	}

	private String extractEmail(byte[] body) {
		try {
			JsonNode node = objectMapper.readTree(body);
			JsonNode email = node == null ? null : node.get("email");
			if (email != null && email.isTextual()) {
				return email.asText().trim().toLowerCase();
			}
		} catch (IOException ignored) {
			// fall through: unparsable bodies share one bucket per IP and fail validation later
		}
		return "";
	}

	private String resolveClientIp(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		if (forwarded != null && !forwarded.isBlank()) {
			return forwarded.split(",")[0].trim();
		}
		return request.getRemoteAddr();
	}

	/** Lets the filter peek at the (size-capped) body and still pass it on to the controller. */
	private static final class CachedBodyRequest extends HttpServletRequestWrapper {
		private final byte[] body;

		CachedBodyRequest(HttpServletRequest request) throws IOException {
			super(request);
			byte[] read = request.getInputStream().readNBytes(MAX_BODY_BYTES);
			this.body = read;
		}

		byte[] body() {
			return body;
		}

		@Override
		public ServletInputStream getInputStream() {
			ByteArrayInputStream in = new ByteArrayInputStream(body);
			return new ServletInputStream() {
				@Override
				public boolean isFinished() {
					return in.available() == 0;
				}

				@Override
				public boolean isReady() {
					return true;
				}

				@Override
				public void setReadListener(ReadListener listener) {
					throw new UnsupportedOperationException();
				}

				@Override
				public int read() {
					return in.read();
				}
			};
		}

		@Override
		public BufferedReader getReader() {
			return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
		}
	}
}
