package com.attia.advanced_auth_api.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.attia.advanced_auth_api.config.RateLimitRule;
import com.attia.advanced_auth_api.service.RateLimitService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitingFilterTest {
	private RateLimitService rateLimitService;
	private RateLimitingFilter filter;
	private FilterChain chain;

	@BeforeEach
	void setUp() {
		rateLimitService = mock(RateLimitService.class);
		filter = new RateLimitingFilter(rateLimitService);
		chain = mock(FilterChain.class);
		when(rateLimitService.tryConsume(any(), any())).thenReturn(OptionalLong.empty());
	}

	private MockHttpServletRequest post(String path, String body) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
		request.setRemoteAddr("9.9.9.9");
		request.setContentType("application/json");
		request.setContent(body.getBytes(StandardCharsets.UTF_8));
		return request;
	}

	@Test
	void loginRule_isStillIpOnly_5PerMinute() throws Exception {
		MockHttpServletRequest request = post("/api/v1/auth/login", "{\"email\":\"a@b.co\"}");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		ArgumentCaptor<RateLimitRule> rule = ArgumentCaptor.forClass(RateLimitRule.class);
		verify(rateLimitService).tryConsume(rule.capture(), eq("9.9.9.9"));
		assertThat(rule.getValue().name()).isEqualTo("login");
		assertThat(rule.getValue().capacity()).isEqualTo(5);
		verify(chain).doFilter(any(), any());
	}

	@Test
	void registerRule_isFivePerHourPerIp() throws Exception {
		filter.doFilter(post("/api/v1/auth/register", "{}"), new MockHttpServletResponse(), chain);

		ArgumentCaptor<RateLimitRule> rule = ArgumentCaptor.forClass(RateLimitRule.class);
		verify(rateLimitService).tryConsume(rule.capture(), eq("9.9.9.9"));
		assertThat(rule.getValue().name()).isEqualTo("register");
		assertThat(rule.getValue().capacity()).isEqualTo(5);
		assertThat(rule.getValue().window().toHours()).isEqualTo(1);
	}

	@Test
	void forgotRule_isThreePerHour_keyedByIpAndLowercasedEmail() throws Exception {
		MockHttpServletRequest request = post("/api/v1/auth/forgot-password", "{\"email\":\" Ghost@Example.COM \"}");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		ArgumentCaptor<RateLimitRule> rule = ArgumentCaptor.forClass(RateLimitRule.class);
		verify(rateLimitService).tryConsume(rule.capture(), eq("9.9.9.9|ghost@example.com"));
		assertThat(rule.getValue().capacity()).isEqualTo(3);
		assertThat(rule.getValue().window().toHours()).isEqualTo(1);
	}

	@Test
	void forgotRule_stillDeliversTheBodyToTheController() throws Exception {
		MockHttpServletRequest request = post("/api/v1/auth/forgot-password", "{\"email\":\"a@b.co\"}");
		ArgumentCaptor<HttpServletRequest> passed = ArgumentCaptor.forClass(HttpServletRequest.class);

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		verify(chain).doFilter(passed.capture(), any());
		String body = new String(passed.getValue().getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(body).isEqualTo("{\"email\":\"a@b.co\"}");
	}

	@Test
	void forgotRule_garbageBody_doesNotCrash_andSharesOneBucketPerIp() throws Exception {
		filter.doFilter(post("/api/v1/auth/forgot-password", "{nope"), new MockHttpServletResponse(), chain);

		verify(rateLimitService).tryConsume(any(), eq("9.9.9.9|"));
		verify(chain).doFilter(any(), any());
	}

	@Test
	void overLimit_is429ProblemJson_withRetryAfter_andChainIsNotCalled() throws Exception {
		when(rateLimitService.tryConsume(any(), any())).thenReturn(OptionalLong.of(42));
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(post("/api/v1/auth/register", "{}"), response, chain);

		assertThat(response.getStatus()).isEqualTo(429);
		assertThat(response.getHeader("Retry-After")).isEqualTo("42");
		assertThat(response.getContentType()).startsWith("application/problem+json");
		assertThat(response.getContentAsString())
				.contains("\"code\":\"RATE_LIMITED\"")
				.contains("\"status\":429")
				.contains("\"errors\":[]");
		verify(chain, never()).doFilter(any(), any());
	}

	@Test
	void unrelatedRoutesAndMethods_areNotRateLimited() throws Exception {
		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/auth/login"), new MockHttpServletResponse(), chain);
		filter.doFilter(post("/api/v1/auth/refresh", "{}"), new MockHttpServletResponse(), chain);

		verify(rateLimitService, never()).tryConsume(any(), any());
		verify(chain, org.mockito.Mockito.times(2)).doFilter(any(), any());
	}

	@Test
	void usesFirstForwardedAddress() throws Exception {
		MockHttpServletRequest request = post("/api/v1/auth/register", "{}");
		request.addHeader("X-Forwarded-For", "5.5.5.5, 6.6.6.6");

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		verify(rateLimitService).tryConsume(any(), eq("5.5.5.5"));
	}
}
