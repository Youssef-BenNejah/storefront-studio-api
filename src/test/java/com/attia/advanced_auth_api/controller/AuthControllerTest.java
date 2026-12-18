package com.attia.advanced_auth_api.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.config.JwtProperties;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.dto.SessionResponse;
import com.attia.advanced_auth_api.dto.UserResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.filter.JwtAuthenticationFilter;
import com.attia.advanced_auth_api.filter.RateLimitingFilter;
import com.attia.advanced_auth_api.service.AuthResult;
import com.attia.advanced_auth_api.service.AuthService;
import com.attia.advanced_auth_api.service.EmailVerificationService;
import com.attia.advanced_auth_api.service.PasswordService;
import com.attia.advanced_auth_api.service.SessionService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AuthController.class)
@AutoConfigureMockMvc(addFilters = false)
class AuthControllerTest {
	private static final String STRONG = "Aa1!aaaa";

	@Autowired
	private MockMvc mockMvc;

	@MockBean
	private AuthService authService;
	@MockBean
	private PasswordService passwordService;
	@MockBean
	private EmailVerificationService emailVerificationService;
	@MockBean
	private SessionService sessionService;
	@MockBean
	private AppProperties appProperties;
	@MockBean
	private JwtProperties jwtProperties;
	@MockBean
	private JwtAuthenticationFilter jwtAuthenticationFilter;
	@MockBean
	private RateLimitingFilter rateLimitingFilter;

	@Test
	void login_setsRefreshCookie() throws Exception {
		UserResponse user = userResponse("user-1", "test@example.com");
		AuthResult result = AuthResult.builder()
				.accessToken("access")
				.refreshToken("refresh")
				.user(user)
				.build();
		when(authService.login(any(), any(), any())).thenReturn(result);
		when(appProperties.isDev()).thenReturn(true);
		when(jwtProperties.getRefreshTokenExpiry()).thenReturn(604800000L);

		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"test@example.com\",\"password\":\"Aa1!aaaa\"}"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refresh_token=")))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")));
	}

	@Test
	void login_badCredentials_isProblemJsonWithCode() throws Exception {
		when(authService.login(any(), any(), any()))
				.thenThrow(new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS, "Invalid credentials"));

		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"test@example.com\",\"password\":\"x\"}"))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("BAD_CREDENTIALS"))
				.andExpect(jsonPath("$.status").value(401))
				.andExpect(jsonPath("$.title").value("Unauthorized"))
				.andExpect(jsonPath("$.type").value("/errors/bad-credentials"))
				.andExpect(jsonPath("$.instance").value("/api/v1/auth/login"))
				.andExpect(jsonPath("$.errors").isArray());
	}

	@Test
	void login_lockedAccount_is423WithRetryAfter() throws Exception {
		when(authService.login(any(), any(), any()))
				.thenThrow(new ApiException(HttpStatus.LOCKED, ErrorCode.ACCOUNT_LOCKED, "Account is locked", 120L));

		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"test@example.com\",\"password\":\"x\"}"))
				.andExpect(status().isLocked())
				.andExpect(header().string("Retry-After", "120"))
				.andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
	}

	@Test
	void register_returnsUser_withNewFields() throws Exception {
		UserResponse user = userResponse("user-2", "new@example.com");
		user.setFullName("Nadia Ben Salem");
		when(authService.register(any(), any(), any())).thenReturn(user);

		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"new@example.com\",\"password\":\"Aa1!aaaa\",\"fullName\":\"Nadia Ben Salem\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.email").value("new@example.com"))
				.andExpect(jsonPath("$.data.fullName").value("Nadia Ben Salem"))
				.andExpect(jsonPath("$.data.emailVerified").value(false))
				.andExpect(jsonPath("$.data.stores").isArray());
	}

	@Test
	void register_weakPassword_is400WithFieldErrors() throws Exception {
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"new@example.com\",\"password\":\"weak\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("password"))
				.andExpect(jsonPath("$.errors[0].message").isNotEmpty())
				.andExpect(jsonPath("$.detail").value(containsString("password")));
		verify(authService, never()).register(any(), any(), any());
	}

	@Test
	void register_duplicate_is409EmailTaken() throws Exception {
		when(authService.register(any(), any(), any()))
				.thenThrow(new ApiException(HttpStatus.CONFLICT, ErrorCode.EMAIL_TAKEN, "Email already registered"));

		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"dup@example.com\",\"password\":\"Aa1!aaaa\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
	}

	@Test
	void malformedJson_is400BadRequest() throws Exception {
		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{not json"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void refresh_setsRefreshCookie() throws Exception {
		UserResponse user = userResponse("user-1", "test@example.com");
		AuthResult result = AuthResult.builder()
				.accessToken("new-access")
				.refreshToken("new-refresh")
				.user(user)
				.build();
		when(authService.refresh(eq("refresh"), any(), any())).thenReturn(result);
		when(appProperties.isDev()).thenReturn(true);
		when(jwtProperties.getRefreshTokenExpiry()).thenReturn(604800000L);

		mockMvc.perform(post("/api/v1/auth/refresh")
						.cookie(new Cookie("refresh_token", "refresh")))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refresh_token=")))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/api/v1/auth")));
	}

	@Test
	void logout_clearsRefreshCookie() throws Exception {
		when(appProperties.isDev()).thenReturn(true);

		mockMvc.perform(post("/api/v1/auth/logout")
						.header(HttpHeaders.AUTHORIZATION, "Bearer access-token")
						.cookie(new Cookie("refresh_token", "refresh")))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("refresh_token=")))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

		verify(authService).logout(eq("access-token"), eq("refresh"), any(), any());
	}

	@Test
	void me_returnsCurrentUser() throws Exception {
		UserResponse user = userResponse("user-3", "me@example.com");
		when(authService.getCurrentUser("user-3")).thenReturn(user);

		mockMvc.perform(get("/api/v1/auth/me").principal(authentication("user-3", "me@example.com")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value("user-3"))
				.andExpect(jsonPath("$.data.email").value("me@example.com"))
				.andExpect(jsonPath("$.data.stores").isArray())
				.andExpect(jsonPath("$.data.emailVerified").value(false));
	}

	@Test
	void forgotPassword_alwaysAnswers202() throws Exception {
		mockMvc.perform(post("/api/v1/auth/forgot-password")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"ghost@example.com\"}"))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.success").value(true));

		verify(passwordService).forgotPassword(eq("ghost@example.com"), any(), any());
	}

	@Test
	void forgotPassword_invalidEmail_is400() throws Exception {
		mockMvc.perform(post("/api/v1/auth/forgot-password")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"not-an-email\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("email"));
		verify(passwordService, never()).forgotPassword(anyString(), any(), any());
	}

	@Test
	void resetPassword_returns204() throws Exception {
		mockMvc.perform(post("/api/v1/auth/reset-password")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"abc\",\"newPassword\":\"" + STRONG + "\"}"))
				.andExpect(status().isNoContent());

		verify(passwordService).resetPassword(eq("abc"), eq(STRONG), any(), any());
	}

	@Test
	void resetPassword_weakPassword_is400() throws Exception {
		mockMvc.perform(post("/api/v1/auth/reset-password")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"abc\",\"newPassword\":\"short\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("newPassword"));
	}

	@Test
	void resetPassword_expiredToken_is410() throws Exception {
		doThrow(new ApiException(HttpStatus.GONE, ErrorCode.TOKEN_EXPIRED, "Reset link has expired"))
				.when(passwordService).resetPassword(any(), any(), any(), any());

		mockMvc.perform(post("/api/v1/auth/reset-password")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"abc\",\"newPassword\":\"" + STRONG + "\"}"))
				.andExpect(status().isGone())
				.andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
	}

	@Test
	void changePassword_returns204_andPassesTheRefreshCookie() throws Exception {
		mockMvc.perform(post("/api/v1/auth/change-password")
						.principal(authentication("user-1", "me@example.com"))
						.cookie(new Cookie("refresh_token", "cookie-token"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"currentPassword\":\"Old1!password\",\"newPassword\":\"" + STRONG + "\"}"))
				.andExpect(status().isNoContent());

		verify(passwordService).changePassword(eq("user-1"), eq("Old1!password"), eq(STRONG), eq("cookie-token"), any(), any());
	}

	@Test
	void changePassword_missingCurrentPassword_is400() throws Exception {
		mockMvc.perform(post("/api/v1/auth/change-password")
						.principal(authentication("user-1", "me@example.com"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"newPassword\":\"" + STRONG + "\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
	}

	@Test
	void verifyEmail_returns204() throws Exception {
		mockMvc.perform(post("/api/v1/auth/verify-email")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"abc\"}"))
				.andExpect(status().isNoContent());

		verify(emailVerificationService).verify(eq("abc"), any(), any());
	}

	@Test
	void verifyEmail_blankToken_is400() throws Exception {
		mockMvc.perform(post("/api/v1/auth/verify-email")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void resendVerification_returns202() throws Exception {
		mockMvc.perform(post("/api/v1/auth/resend-verification")
						.principal(authentication("user-1", "me@example.com")))
				.andExpect(status().isAccepted());

		verify(emailVerificationService).resend("user-1");
	}

	@Test
	void resendVerification_alreadyVerified_is409() throws Exception {
		doThrow(new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Email already verified"))
				.when(emailVerificationService).resend("user-1");

		mockMvc.perform(post("/api/v1/auth/resend-verification")
						.principal(authentication("user-1", "me@example.com")))
				.andExpect(status().isConflict());
	}

	@Test
	void sessions_listsWithCurrentFlag() throws Exception {
		SessionResponse session = SessionResponse.builder().id("fam-1").ip("1.2.3.4").userAgent("agent")
				.deviceLabel("Chrome on Windows").createdAt(Instant.parse("2026-03-04T10:00:00Z"))
				.lastUsedAt(Instant.parse("2026-03-04T11:00:00Z")).current(true).build();
		when(sessionService.list("user-1", "cookie-token")).thenReturn(List.of(session));

		mockMvc.perform(get("/api/v1/auth/sessions")
						.principal(authentication("user-1", "me@example.com"))
						.cookie(new Cookie("refresh_token", "cookie-token")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data[0].id").value("fam-1"))
				.andExpect(jsonPath("$.data[0].current").value(true))
				.andExpect(jsonPath("$.data[0].deviceLabel").value("Chrome on Windows"));
	}

	@Test
	void revokeSession_returns204() throws Exception {
		mockMvc.perform(delete("/api/v1/auth/sessions/fam-1")
						.principal(authentication("user-1", "me@example.com")))
				.andExpect(status().isNoContent());

		verify(sessionService).revoke(eq("user-1"), eq("fam-1"), any(), any());
	}

	@Test
	void revokeSession_unknown_is404() throws Exception {
		doThrow(new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Session not found"))
				.when(sessionService).revoke(any(), eq("nope"), any(), any());

		mockMvc.perform(delete("/api/v1/auth/sessions/nope")
						.principal(authentication("user-1", "me@example.com")))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void logoutAll_revokesOthers_keepingCurrent() throws Exception {
		mockMvc.perform(post("/api/v1/auth/logout-all")
						.principal(authentication("user-1", "me@example.com"))
						.cookie(new Cookie("refresh_token", "cookie-token")))
				.andExpect(status().isNoContent());

		verify(sessionService).revokeOthers("user-1", "cookie-token");
	}

	private UsernamePasswordAuthenticationToken authentication(String id, String email) {
		AuthenticatedUser principal = AuthenticatedUser.builder().id(id).email(email).role(Role.USER).build();
		return new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList());
	}

	private UserResponse userResponse(String id, String email) {
		return UserResponse.builder()
				.id(id)
				.email(email)
				.role(Role.USER)
				.createdAt(Instant.parse("2026-03-04T10:00:00Z"))
				.build();
	}
}
