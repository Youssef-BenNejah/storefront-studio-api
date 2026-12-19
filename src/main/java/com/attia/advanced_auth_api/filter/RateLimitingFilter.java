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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Applies the {@link RateLimitRule}s of BACKEND-API.md §9.1 that exist so far. */
@Component
public class RateLimitingFilter extends OncePerRequestFilter {
	static final List<RateLimitRule> RULES = List.of(
			new RateLimitRule("login", "/api/v1/auth/login", 5, Duration.ofMinutes(1), false),
			new RateLimitRule("register", "/api/v1/auth/register", 5, Duration.ofHours(1), false),
			new RateLimitRule("forgot", "/api/v1/auth/forgot-password", 3, Duration.ofHours(1), true),
			new RateLimitRule("login-2fa", "/api/v1/auth/login/2fa", 10, Duration.ofMinutes(1), false),
			new RateLimitRule("2fa-enable", "/api/v1/auth/2fa/enable", 10, Duration.ofMinutes(1), false),
			new RateLimitRule("2fa-disable", "/api/v1/auth/2fa/disable", 10, Duration.ofMinutes(1), false));
	/** T-30: 10 orders per 10 minutes per client IP and store. */
	static final RateLimitRule PLACE_ORDER = new RateLimitRule("place-order", "/api/v1/public/stores/{key}/orders", 10,
			Duration.ofMinutes(10), false);
	private static final Pattern PLACE_ORDER_PATH = Pattern.compile("^/api/v1/public/stores/([^/]+)/orders$");
	/** Phase 6: the per-store public routes. The bucket key is the client IP, the store and (where set) the e-mail. */
	private record StoreRule(Pattern path, RateLimitRule rule) {
	}

	private static StoreRule store(String name, String suffix, int capacity, Duration window, boolean byEmail) {
		return new StoreRule(Pattern.compile("^/api/v1/public/stores/([^/]+)" + suffix + "$"),
				new RateLimitRule(name, "/api/v1/public/stores/{key}" + suffix, capacity, window, byEmail));
	}

	/** BACKEND-API.md 9.1 for shoppers and engagement (T-52 sets the contact form at 3 per 10 minutes). */
	private static final List<StoreRule> STORE_RULES = List.of(
			store("shopper-login", "/account/login", 5, Duration.ofMinutes(1), true),
			store("shopper-register", "/account/register", 5, Duration.ofHours(1), false),
			store("shopper-forgot", "/account/forgot-password", 3, Duration.ofHours(1), true),
			store("shopper-reset", "/account/reset-password", 10, Duration.ofHours(1), false),
			store("newsletter", "/newsletter", 5, Duration.ofMinutes(10), false),
			store("contact", "/contact", 3, Duration.ofMinutes(10), false),
			store("events", "/events", 120, Duration.ofMinutes(1), false),
			store("review", "/products/[^/]+/reviews", 5, Duration.ofMinutes(10), false),
			store("stock-alert", "/products/[^/]+/stock-alerts", 5, Duration.ofMinutes(10), false),
			store("share", "/products/[^/]+/share", 20, Duration.ofMinutes(10), false));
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
		if (rule == PLACE_ORDER) {
			Matcher m = PLACE_ORDER_PATH.matcher(request.getRequestURI());
			subject = subject + "|" + (m.matches() ? m.group(1).toLowerCase() : "");
		} else {
			for (StoreRule candidate : STORE_RULES) {
				Matcher m = candidate.path().matcher(request.getRequestURI());
				if (candidate.rule() == rule && m.matches()) {
					subject = subject + "|" + m.group(1).toLowerCase();
				}
			}
		}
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
		if (PLACE_ORDER_PATH.matcher(path).matches()) {
			return Optional.of(PLACE_ORDER);
		}
		for (StoreRule candidate : STORE_RULES) {
			if (candidate.path().matcher(path).matches()) {
				return Optional.of(candidate.rule());
			}
		}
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
