package com.attia.advanced_auth_api.service;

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
import com.attia.advanced_auth_api.twofactor.TwoFactorService;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import com.attia.advanced_auth_api.util.TokenHasher;
import io.jsonwebtoken.JwtException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
	/**
	 * A rotated token presented again within this window is treated as a lost race between two tabs rather than
	 * theft: the request fails but the session family survives.
	 */
	static final Duration REUSE_GRACE = Duration.ofSeconds(10);

	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenProvider jwtTokenProvider;
	private final TokenBlacklistService tokenBlacklistService;
	private final SecurityProperties securityProperties;
	private final AuditService auditService;
	private final SessionService sessionService;
	private final EmailVerificationService emailVerificationService;
	private final StoreMembershipLookup storeMembershipLookup;
	private final TwoFactorService twoFactor;

	public AuthService(
			UserRepository userRepository,
			RefreshTokenRepository refreshTokenRepository,
			PasswordEncoder passwordEncoder,
			JwtTokenProvider jwtTokenProvider,
			TokenBlacklistService tokenBlacklistService,
			SecurityProperties securityProperties,
			AuditService auditService,
			SessionService sessionService,
			EmailVerificationService emailVerificationService,
			StoreMembershipLookup storeMembershipLookup,
			TwoFactorService twoFactor) {
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenProvider = jwtTokenProvider;
		this.tokenBlacklistService = tokenBlacklistService;
		this.securityProperties = securityProperties;
		this.auditService = auditService;
		this.sessionService = sessionService;
		this.emailVerificationService = emailVerificationService;
		this.storeMembershipLookup = storeMembershipLookup;
		this.twoFactor = twoFactor;
	}

	public UserResponse register(RegisterRequest request, String ipAddress, String userAgent) {
		String email = request.getEmail().trim().toLowerCase();
		if (userRepository.existsByEmail(email)) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.EMAIL_TAKEN, "Email already registered");
		}
		String fullName = request.getFullName() == null || request.getFullName().isBlank()
				? null
				: request.getFullName().trim();
		UserDocument user = UserDocument.builder()
				.email(email)
				.fullName(fullName)
				.passwordHash(passwordEncoder.encode(request.getPassword()))
				.role(Role.USER)
				.build();
		userRepository.save(user);
		auditService.log(user.getId(), AuditAction.REGISTER, ipAddress, userAgent);
		emailVerificationService.issueAndSend(user);
		return toUserResponse(user);
	}

	public AuthResult login(LoginRequest request, String ipAddress, String userAgent) {
		UserDocument user = userRepository.findByEmail(request.getEmail().trim().toLowerCase())
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS, "Invalid credentials"));
		if (!user.isEnabled()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCOUNT_DISABLED, "Account disabled");
		}
		unlockIfExpired(user);
		if (user.isLocked()) {
			auditService.log(user.getId(), AuditAction.LOGIN_FAILED, ipAddress, userAgent);
			throw new ApiException(HttpStatus.LOCKED, ErrorCode.ACCOUNT_LOCKED, "Account is locked",
					secondsUntil(user.getLockExpiresAt()));
		}
		if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
			handleFailedLogin(user);
			auditService.log(user.getId(), AuditAction.LOGIN_FAILED, ipAddress, userAgent);
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS, "Invalid credentials");
		}
		if (user.isTwoFactorEnabled()) {
			// A-02: the password was right; no session until the second factor (A-17)
			return AuthResult.builder().challengeToken(twoFactor.newChallenge(user.getId())).build();
		}
		resetFailedAttempts(user);
		return issueSession(user, ipAddress, userAgent);
	}

	/** A-17: the second step of a login that answered {@code twoFactorRequired}. */
	public AuthResult completeTwoFactorLogin(String challengeToken, String code, String recoveryCode,
			String ipAddress, String userAgent) {
		UserDocument user = twoFactor.userOfChallenge(challengeToken);
		if (!user.isEnabled() || !user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.TWO_FACTOR_INVALID,
					"The sign-in expired, start again");
		}
		unlockIfExpired(user);
		if (user.isLocked()) {
			throw new ApiException(HttpStatus.LOCKED, ErrorCode.ACCOUNT_LOCKED, "Account is locked",
					secondsUntil(user.getLockExpiresAt()));
		}
		try {
			twoFactor.verifySecondFactor(user, code, recoveryCode);
		} catch (ApiException ex) {
			handleFailedLogin(user);
			auditService.log(user.getId(), AuditAction.LOGIN_FAILED, ipAddress, userAgent);
			throw ex;
		}
		// verifySecondFactor changed the user document (replay guard, used recovery code): saving the copy loaded
		// before would put the old values back, so reload first
		UserDocument fresh = userRepository.findById(user.getId()).orElse(user);
		resetFailedAttempts(fresh);
		return issueSession(fresh, ipAddress, userAgent);
	}

	private AuthResult issueSession(UserDocument user, String ipAddress, String userAgent) {
		String accessToken = jwtTokenProvider.generateAccessToken(user);
		String refreshToken = jwtTokenProvider.generateRefreshToken(user);
		saveRefreshToken(user, refreshToken, UUID.randomUUID().toString(), Instant.now(), ipAddress, userAgent);
		auditService.log(user.getId(), AuditAction.LOGIN, ipAddress, userAgent);
		return AuthResult.builder()
				.accessToken(accessToken)
				.refreshToken(refreshToken)
				.user(toUserResponse(user))
				.build();
	}

	public AuthResult refresh(String refreshToken, String ipAddress, String userAgent) {
		if (refreshToken == null || refreshToken.isBlank()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Refresh token missing");
		}
		String tokenType;
		String userId;
		try {
			tokenType = jwtTokenProvider.getTokenType(refreshToken);
			userId = jwtTokenProvider.getSubject(refreshToken);
		} catch (JwtException | IllegalArgumentException ex) {
			throw invalidRefreshToken();
		}
		if (!"refresh".equals(tokenType)) {
			throw invalidRefreshToken();
		}
		UserDocument user = userRepository.findById(userId).orElseThrow(this::invalidRefreshToken);
		if (!user.isEnabled()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCOUNT_DISABLED, "Account disabled");
		}
		RefreshTokenDocument stored = refreshTokenRepository.findByTokenHash(TokenHasher.sha256(refreshToken))
				.filter(token -> userId.equals(token.getUserId()))
				.orElseThrow(this::invalidRefreshToken);
		Instant now = Instant.now();
		if (stored.isRevoked()) {
			handleReuse(stored, userId, now, ipAddress, userAgent);
			throw invalidRefreshToken();
		}

		stored.setRevoked(true);
		stored.setRotatedAt(now);
		refreshTokenRepository.save(stored);

		String family = stored.getFamily() != null ? stored.getFamily() : UUID.randomUUID().toString();
		Instant sessionStartedAt = stored.getSessionStartedAt() != null ? stored.getSessionStartedAt() : stored.getCreatedAt();
		String newAccessToken = jwtTokenProvider.generateAccessToken(user);
		String newRefreshToken = jwtTokenProvider.generateRefreshToken(user);
		saveRefreshToken(user, newRefreshToken, family, sessionStartedAt, ipAddress, userAgent);
		auditService.log(user.getId(), AuditAction.REFRESH, ipAddress, userAgent);
		return AuthResult.builder()
				.accessToken(newAccessToken)
				.refreshToken(newRefreshToken)
				.user(toUserResponse(user))
				.build();
	}

	public void logout(String accessToken, String refreshToken, String ipAddress, String userAgent) {
		if (accessToken != null && !accessToken.isBlank()) {
			tokenBlacklistService.blacklist(accessToken);
		}
		if (refreshToken != null && !refreshToken.isBlank()) {
			try {
				RefreshTokenDocument stored = refreshTokenRepository.findByTokenHash(TokenHasher.sha256(refreshToken))
						.orElse(null);
				if (stored != null) {
					sessionService.revokeFamily(stored.getUserId(), stored.getFamily());
					if (!stored.isRevoked()) {
						stored.setRevoked(true);
						refreshTokenRepository.save(stored);
					}
					auditService.log(stored.getUserId(), AuditAction.LOGOUT, ipAddress, userAgent);
				}
			} catch (Exception ex) {
				// ignore invalid refresh token during logout
			}
		}
	}

	public UserResponse getCurrentUser(String userId) {
		UserDocument user = userRepository.findById(userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "User not found"));
		return toUserResponse(user);
	}

	private void handleReuse(RefreshTokenDocument stored, String userId, Instant now, String ip, String userAgent) {
		boolean raceWithinGrace = stored.getRotatedAt() != null
				&& Duration.between(stored.getRotatedAt(), now).compareTo(REUSE_GRACE) <= 0;
		if (raceWithinGrace) {
			return;
		}
		sessionService.revokeFamily(userId, stored.getFamily());
		auditService.log(userId, AuditAction.REFRESH_REUSE_DETECTED, ip, userAgent);
	}

	private void saveRefreshToken(UserDocument user, String refreshToken, String family, Instant sessionStartedAt,
			String ip, String userAgent) {
		RefreshTokenDocument doc = RefreshTokenDocument.builder()
				.userId(user.getId())
				.tokenHash(TokenHasher.sha256(refreshToken))
				.family(family)
				.ip(ip)
				.userAgent(userAgent)
				.sessionStartedAt(sessionStartedAt)
				.lastUsedAt(Instant.now())
				.revoked(false)
				.expiresAt(jwtTokenProvider.getExpiration(refreshToken))
				.build();
		refreshTokenRepository.save(doc);
	}

	private ApiException invalidRefreshToken() {
		return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Invalid refresh token");
	}

	private Long secondsUntil(Instant instant) {
		if (instant == null) {
			return null;
		}
		return Math.max(1, Duration.between(Instant.now(), instant).toSeconds());
	}

	private void handleFailedLogin(UserDocument user) {
		int failed = user.getFailedAttempts() + 1;
		user.setFailedAttempts(failed);
		if (failed >= securityProperties.getMaxLoginAttempts()) {
			user.setLocked(true);
			user.setLockExpiresAt(Instant.now().plusSeconds(securityProperties.getLockDurationMinutes() * 60L));
		}
		userRepository.save(user);
	}

	private void resetFailedAttempts(UserDocument user) {
		user.setFailedAttempts(0);
		user.setLocked(false);
		user.setLockExpiresAt(null);
		userRepository.save(user);
	}

	private void unlockIfExpired(UserDocument user) {
		if (user.isLocked() && user.getLockExpiresAt() != null
				&& user.getLockExpiresAt().isBefore(Instant.now())) {
			user.setLocked(false);
			user.setFailedAttempts(0);
			user.setLockExpiresAt(null);
			userRepository.save(user);
		}
	}

	private UserResponse toUserResponse(UserDocument user) {
		return UserResponse.builder()
				.id(user.getId())
				.email(user.getEmail())
				.fullName(user.getFullName())
				.role(user.getRole())
				.emailVerified(user.isEmailVerified())
				.twoFactorEnabled(user.isTwoFactorEnabled())
				.createdAt(user.getCreatedAt())
				.stores(storeMembershipLookup.membershipsFor(user.getId()))
				.build();
	}
}
