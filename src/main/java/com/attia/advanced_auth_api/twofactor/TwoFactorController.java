package com.attia.advanced_auth_api.twofactor;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.config.JwtProperties;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.AuthResponse;
import com.attia.advanced_auth_api.service.AuthResult;
import com.attia.advanced_auth_api.service.AuthService;
import com.attia.advanced_auth_api.twofactor.TwoFactorService.Enabled;
import com.attia.advanced_auth_api.twofactor.TwoFactorService.Setup;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import lombok.Data;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A-14 … A-18 (BACKEND-API.md section 5.A). */
@RestController
@RequestMapping("/api/v1/auth")
public class TwoFactorController {
	private final TwoFactorService twoFactor;
	private final AuthService auth;
	private final AppProperties app;
	private final JwtProperties jwt;

	public TwoFactorController(TwoFactorService twoFactor, AuthService auth, AppProperties app, JwtProperties jwt) {
		this.twoFactor = twoFactor;
		this.auth = auth;
		this.app = app;
		this.jwt = jwt;
	}

	@Data
	public static class CodeRequest {
		private String code;
		private String recoveryCode;
	}

	@Data
	public static class DisableRequest {
		private String password;
		private String code;
		private String recoveryCode;
	}

	@Data
	public static class ChallengeRequest {
		private String challengeToken;
		private String code;
		private String recoveryCode;
	}

	@PostMapping("/2fa/setup")
	public ResponseEntity<ApiResponse<Setup>> setup(Authentication authentication) {
		return ResponseEntity.ok(ApiResponse.success("Scan the QR code", twoFactor.setup(id(authentication))));
	}

	@PostMapping("/2fa/enable")
	public ResponseEntity<ApiResponse<Enabled>> enable(@RequestBody CodeRequest request,
			Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Two-factor authentication is on",
				twoFactor.enable(id(authentication), request.getCode(), ip(http), http.getHeader("User-Agent"))));
	}

	@PostMapping("/2fa/disable")
	public ResponseEntity<Void> disable(@RequestBody DisableRequest request, Authentication authentication,
			HttpServletRequest http) {
		twoFactor.disable(id(authentication), request.getPassword(), request.getCode(), request.getRecoveryCode(),
				ip(http),
				http.getHeader("User-Agent"));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/2fa/recovery-codes")
	public ResponseEntity<ApiResponse<Enabled>> recoveryCodes(@RequestBody CodeRequest request,
			Authentication authentication) {
		return ResponseEntity.ok(ApiResponse.success("New recovery codes",
				twoFactor.regenerateRecoveryCodes(id(authentication), request.getCode(), request.getRecoveryCode())));
	}

	/** A-17: finishes a login that answered {@code twoFactorRequired}. */
	@PostMapping("/login/2fa")
	public ResponseEntity<ApiResponse<AuthResponse>> login(@RequestBody ChallengeRequest request,
			HttpServletRequest http, HttpServletResponse response) {
		AuthResult result = auth.completeTwoFactorLogin(request.getChallengeToken(), request.getCode(),
				request.getRecoveryCode(), ip(http), http.getHeader("User-Agent"));
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from("refresh_token", result.getRefreshToken())
				.httpOnly(true).secure(!app.isDev()).sameSite("Strict").path("/api/v1/auth")
				.maxAge(Duration.ofMillis(jwt.getRefreshTokenExpiry())).build().toString());
		return ResponseEntity.ok(ApiResponse.success("Login successful", AuthResponse.builder()
				.accessToken(result.getAccessToken()).user(result.getUser()).build()));
	}

	private static String id(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
