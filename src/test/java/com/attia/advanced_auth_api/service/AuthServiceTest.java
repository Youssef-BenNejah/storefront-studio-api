package com.attia.advanced_auth_api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.attia.advanced_auth_api.config.SecurityProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.LoginRequest;
import com.attia.advanced_auth_api.dto.RegisterRequest;
import com.attia.advanced_auth_api.dto.UserResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.RefreshTokenRepository;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.store.StoreMembershipLookup;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
	@Mock
	private UserRepository userRepository;
	@Mock
	private RefreshTokenRepository refreshTokenRepository;
	@Mock
	private PasswordEncoder passwordEncoder;
	@Mock
	private JwtTokenProvider jwtTokenProvider;
	@Mock
	private TokenBlacklistService tokenBlacklistService;
	@Mock
	private SecurityProperties securityProperties;
	@Mock
	private AuditService auditService;
	@Mock
	private SessionService sessionService;
	@Mock
	private EmailVerificationService emailVerificationService;
	@Mock
	private StoreMembershipLookup storeMembershipLookup;
	@Mock
	private com.attia.advanced_auth_api.twofactor.TwoFactorService twoFactor;

	private AuthService authService;

	@BeforeEach
	void setUp() {
		authService = new AuthService(
				userRepository,
				refreshTokenRepository,
				passwordEncoder,
				jwtTokenProvider,
				tokenBlacklistService,
				securityProperties,
				auditService,
				sessionService,
				emailVerificationService,
				storeMembershipLookup,
				twoFactor);
	}

	@Test
	void register_createsUser_andReturnsResponse() {
		RegisterRequest request = RegisterRequest.builder()
				.email("Test@Example.com")
				.password("Aa1!aaaa")
				.build();

		when(userRepository.existsByEmail("test@example.com")).thenReturn(false);
		when(passwordEncoder.encode("Aa1!aaaa")).thenReturn("hashed");
		when(userRepository.save(any(UserDocument.class))).thenAnswer(invocation -> {
			UserDocument saved = invocation.getArgument(0);
			saved.setId("user-1");
			saved.setCreatedAt(Instant.parse("2026-03-04T10:00:00Z"));
			return saved;
		});
		doNothing().when(auditService).log(eq("user-1"), eq(AuditAction.REGISTER), any(), any());

		UserResponse response = authService.register(request, "1.2.3.4", "agent");

		assertThat(response.getId()).isEqualTo("user-1");
		assertThat(response.getEmail()).isEqualTo("test@example.com");
		assertThat(response.getRole()).isEqualTo(Role.USER);
		verify(userRepository).save(any(UserDocument.class));
		verify(auditService).log("user-1", AuditAction.REGISTER, "1.2.3.4", "agent");
	}

	@Test
	void register_duplicateEmail_throwsConflict() {
		RegisterRequest request = RegisterRequest.builder()
				.email("test@example.com")
				.password("Aa1!aaaa")
				.build();
		when(userRepository.existsByEmail("test@example.com")).thenReturn(true);

		assertThatThrownBy(() -> authService.register(request, "1.2.3.4", "agent"))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("409 CONFLICT");
		verify(userRepository, never()).save(any(UserDocument.class));
	}

	@Test
	void login_success_returnsTokensAndUser() {
		LoginRequest request = LoginRequest.builder()
				.email("test@example.com")
				.password("Aa1!aaaa")
				.build();
		UserDocument user = UserDocument.builder()
				.id("user-1")
				.email("test@example.com")
				.passwordHash("hashed")
				.role(Role.USER)
				.enabled(true)
				.locked(false)
				.failedAttempts(0)
				.build();

		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));
		when(passwordEncoder.matches("Aa1!aaaa", "hashed")).thenReturn(true);
		when(jwtTokenProvider.generateAccessToken(user)).thenReturn("access");
		when(jwtTokenProvider.generateRefreshToken(user)).thenReturn("refresh");
		when(jwtTokenProvider.getExpiration("refresh")).thenReturn(Instant.parse("2026-03-05T10:00:00Z"));

		AuthResult result = authService.login(request, "1.2.3.4", "agent");

		assertThat(result.getAccessToken()).isEqualTo("access");
		assertThat(result.getRefreshToken()).isEqualTo("refresh");
		assertThat(result.getUser().getId()).isEqualTo("user-1");
		verify(refreshTokenRepository).save(any(RefreshTokenDocument.class));
		verify(auditService).log("user-1", AuditAction.LOGIN, "1.2.3.4", "agent");
	}

	@Test
	void login_wrongPassword_incrementsAttempts_andLocksWhenThresholdReached() {
		LoginRequest request = LoginRequest.builder()
				.email("test@example.com")
				.password("WrongPass1!")
				.build();
		UserDocument user = UserDocument.builder()
				.id("user-1")
				.email("test@example.com")
				.passwordHash("hashed")
				.role(Role.USER)
				.enabled(true)
				.locked(false)
				.failedAttempts(2)
				.build();

		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));
		when(passwordEncoder.matches("WrongPass1!", "hashed")).thenReturn(false);
		when(securityProperties.getMaxLoginAttempts()).thenReturn(3);
		when(securityProperties.getLockDurationMinutes()).thenReturn(30);

		assertThatThrownBy(() -> authService.login(request, "1.2.3.4", "agent"))
				.isInstanceOf(ResponseStatusException.class)
				.hasMessageContaining("401 UNAUTHORIZED");

		ArgumentCaptor<UserDocument> captor = ArgumentCaptor.forClass(UserDocument.class);
		verify(userRepository).save(captor.capture());
		UserDocument saved = captor.getValue();
		assertThat(saved.getFailedAttempts()).isEqualTo(3);
		assertThat(saved.isLocked()).isTrue();
		assertThat(saved.getLockExpiresAt()).isNotNull();
		verify(auditService).log("user-1", AuditAction.LOGIN_FAILED, "1.2.3.4", "agent");
	}

	@Test
	void refresh_success_rotatesToken_andRevokesOld() {
		UserDocument user = UserDocument.builder()
				.id("user-1")
				.email("test@example.com")
				.passwordHash("hashed")
				.role(Role.USER)
				.enabled(true)
				.build();
		String oldRefresh = "old-refresh-token";
		String hashedOld = sha256Base64(oldRefresh);
		RefreshTokenDocument stored = RefreshTokenDocument.builder()
				.id("rt-1")
				.userId("user-1")
				.tokenHash(hashedOld)
				.revoked(false)
				.expiresAt(Instant.parse("2026-03-05T10:00:00Z"))
				.build();

		when(jwtTokenProvider.getTokenType(oldRefresh)).thenReturn("refresh");
		when(jwtTokenProvider.getSubject(oldRefresh)).thenReturn("user-1");
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(refreshTokenRepository.findByTokenHash(hashedOld)).thenReturn(Optional.of(stored));
		when(jwtTokenProvider.generateAccessToken(user)).thenReturn("new-access");
		when(jwtTokenProvider.generateRefreshToken(user)).thenReturn("new-refresh");
		when(jwtTokenProvider.getExpiration("new-refresh")).thenReturn(Instant.parse("2026-03-06T10:00:00Z"));

		AuthResult result = authService.refresh(oldRefresh, "1.2.3.4", "agent");

		assertThat(result.getAccessToken()).isEqualTo("new-access");
		assertThat(result.getRefreshToken()).isEqualTo("new-refresh");
		verify(refreshTokenRepository).save(stored);
		assertThat(stored.isRevoked()).isTrue();
		verify(auditService).log("user-1", AuditAction.REFRESH, "1.2.3.4", "agent");
	}

	@Test
	void register_storesFullName_andSendsVerificationLink() {
		RegisterRequest request = RegisterRequest.builder()
				.email("new@example.com")
				.password("Aa1!aaaa")
				.fullName("  Nadia Ben Salem ")
				.build();
		when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
		when(passwordEncoder.encode("Aa1!aaaa")).thenReturn("hashed");
		when(userRepository.save(any(UserDocument.class))).thenAnswer(invocation -> {
			UserDocument saved = invocation.getArgument(0);
			saved.setId("user-9");
			return saved;
		});

		UserResponse response = authService.register(request, "1.2.3.4", "agent");

		assertThat(response.getFullName()).isEqualTo("Nadia Ben Salem");
		assertThat(response.isEmailVerified()).isFalse();
		assertThat(response.getStores()).isEmpty();
		verify(emailVerificationService).issueAndSend(any(UserDocument.class));
	}

	@Test
	void register_duplicateEmail_hasEmailTakenCode() {
		RegisterRequest request = RegisterRequest.builder().email("test@example.com").password("Aa1!aaaa").build();
		when(userRepository.existsByEmail("test@example.com")).thenReturn(true);

		assertThatThrownBy(() -> authService.register(request, "1.2.3.4", "agent"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getCode()).isEqualTo(ErrorCode.EMAIL_TAKEN);
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
				});
	}

	@Test
	void login_savesRefreshTokenWithFamilyIpAndUserAgent() {
		LoginRequest request = LoginRequest.builder().email("test@example.com").password("Aa1!aaaa").build();
		UserDocument user = UserDocument.builder().id("user-1").email("test@example.com")
				.passwordHash("hashed").role(Role.USER).build();
		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));
		when(passwordEncoder.matches("Aa1!aaaa", "hashed")).thenReturn(true);
		when(jwtTokenProvider.generateAccessToken(user)).thenReturn("access");
		when(jwtTokenProvider.generateRefreshToken(user)).thenReturn("refresh");
		when(jwtTokenProvider.getExpiration("refresh")).thenReturn(Instant.parse("2026-03-05T10:00:00Z"));

		authService.login(request, "1.2.3.4", "agent");

		ArgumentCaptor<RefreshTokenDocument> captor = ArgumentCaptor.forClass(RefreshTokenDocument.class);
		verify(refreshTokenRepository).save(captor.capture());
		RefreshTokenDocument saved = captor.getValue();
		assertThat(saved.getFamily()).isNotBlank();
		assertThat(saved.getIp()).isEqualTo("1.2.3.4");
		assertThat(saved.getUserAgent()).isEqualTo("agent");
		assertThat(saved.getSessionStartedAt()).isNotNull();
		assertThat(saved.getTokenHash()).isEqualTo(sha256Base64("refresh"));
	}

	@Test
	void login_lockedAccount_returns423WithRetryAfter() {
		LoginRequest request = LoginRequest.builder().email("test@example.com").password("Aa1!aaaa").build();
		UserDocument user = UserDocument.builder().id("user-1").email("test@example.com").passwordHash("hashed")
				.role(Role.USER).enabled(true).locked(true)
				.lockExpiresAt(Instant.now().plusSeconds(600)).build();
		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.login(request, "1.2.3.4", "agent"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
					assertThat(ex.getCode()).isEqualTo(ErrorCode.ACCOUNT_LOCKED);
					assertThat(ex.getRetryAfterSeconds()).isBetween(590L, 600L);
				});
	}

	@Test
	void refresh_keepsFamilyAndSessionStart_onRotation() {
		UserDocument user = UserDocument.builder().id("user-1").email("test@example.com").role(Role.USER).enabled(true).build();
		Instant started = Instant.parse("2026-03-01T10:00:00Z");
		RefreshTokenDocument stored = RefreshTokenDocument.builder().id("rt-1").userId("user-1")
				.tokenHash(sha256Base64("old")).family("fam-1").sessionStartedAt(started).revoked(false).build();
		when(jwtTokenProvider.getTokenType("old")).thenReturn("refresh");
		when(jwtTokenProvider.getSubject("old")).thenReturn("user-1");
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(refreshTokenRepository.findByTokenHash(sha256Base64("old"))).thenReturn(Optional.of(stored));
		when(jwtTokenProvider.generateRefreshToken(user)).thenReturn("new");
		when(jwtTokenProvider.getExpiration("new")).thenReturn(Instant.parse("2026-03-06T10:00:00Z"));

		authService.refresh("old", "5.6.7.8", "agent-2");

		ArgumentCaptor<RefreshTokenDocument> captor = ArgumentCaptor.forClass(RefreshTokenDocument.class);
		verify(refreshTokenRepository, org.mockito.Mockito.times(2)).save(captor.capture());
		RefreshTokenDocument fresh = captor.getAllValues().get(1);
		assertThat(fresh.getFamily()).isEqualTo("fam-1");
		assertThat(fresh.getSessionStartedAt()).isEqualTo(started);
		assertThat(fresh.getIp()).isEqualTo("5.6.7.8");
		assertThat(stored.getRotatedAt()).isNotNull();
	}

	@Test
	void refresh_reuseOfRotatedToken_revokesWholeFamily() {
		UserDocument user = UserDocument.builder().id("user-1").email("test@example.com").role(Role.USER).enabled(true).build();
		RefreshTokenDocument stolen = RefreshTokenDocument.builder().id("rt-1").userId("user-1")
				.tokenHash(sha256Base64("old")).family("fam-1").revoked(true)
				.rotatedAt(Instant.now().minusSeconds(3600)).build();
		when(jwtTokenProvider.getTokenType("old")).thenReturn("refresh");
		when(jwtTokenProvider.getSubject("old")).thenReturn("user-1");
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(refreshTokenRepository.findByTokenHash(sha256Base64("old"))).thenReturn(Optional.of(stolen));

		assertThatThrownBy(() -> authService.refresh("old", "1.2.3.4", "agent"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

		verify(sessionService).revokeFamily("user-1", "fam-1");
		verify(auditService).log("user-1", AuditAction.REFRESH_REUSE_DETECTED, "1.2.3.4", "agent");
		verify(jwtTokenProvider, never()).generateAccessToken(any());
	}

	@Test
	void refresh_reuseWithinGraceWindow_failsButKeepsFamily() {
		UserDocument user = UserDocument.builder().id("user-1").email("test@example.com").role(Role.USER).enabled(true).build();
		RefreshTokenDocument raced = RefreshTokenDocument.builder().id("rt-1").userId("user-1")
				.tokenHash(sha256Base64("old")).family("fam-1").revoked(true)
				.rotatedAt(Instant.now().minusSeconds(2)).build();
		when(jwtTokenProvider.getTokenType("old")).thenReturn("refresh");
		when(jwtTokenProvider.getSubject("old")).thenReturn("user-1");
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(refreshTokenRepository.findByTokenHash(sha256Base64("old"))).thenReturn(Optional.of(raced));

		assertThatThrownBy(() -> authService.refresh("old", "1.2.3.4", "agent"))
				.isInstanceOf(ApiException.class);

		verify(sessionService, never()).revokeFamily(any(), any());
	}

	@Test
	void refresh_unknownToken_returns401() {
		UserDocument user = UserDocument.builder().id("user-1").role(Role.USER).enabled(true).build();
		when(jwtTokenProvider.getTokenType("ghost")).thenReturn("refresh");
		when(jwtTokenProvider.getSubject("ghost")).thenReturn("user-1");
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(refreshTokenRepository.findByTokenHash(sha256Base64("ghost"))).thenReturn(Optional.empty());

		assertThatThrownBy(() -> authService.refresh("ghost", "1.2.3.4", "agent"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
	}

	@Test
	void logout_revokesWholeSessionFamily_andBlacklistsAccessToken() {
		RefreshTokenDocument stored = RefreshTokenDocument.builder().id("rt-1").userId("user-1")
				.tokenHash(sha256Base64("refresh")).family("fam-1").revoked(false).build();
		when(refreshTokenRepository.findByTokenHash(sha256Base64("refresh"))).thenReturn(Optional.of(stored));

		authService.logout("access", "refresh", "1.2.3.4", "agent");

		verify(tokenBlacklistService).blacklist("access");
		verify(sessionService).revokeFamily("user-1", "fam-1");
		verify(auditService).log("user-1", AuditAction.LOGOUT, "1.2.3.4", "agent");
	}

	private String sha256Base64(String value) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
			return Base64.getEncoder().encodeToString(hashed);
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
