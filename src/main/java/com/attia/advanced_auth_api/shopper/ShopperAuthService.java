package com.attia.advanced_auth_api.shopper;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.config.SecurityProperties;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.service.TokenBlacklistService;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ChangePasswordRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.LoginRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.RegisterRequest;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import com.attia.advanced_auth_api.util.TokenHasher;
import com.attia.advanced_auth_api.webhook.WebhookService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** U-01 … U-04, U-07, U-08: shopper sign-up, sign-in with lockout, rotating refresh tokens and passwords. */
@Service
public class ShopperAuthService {
	/** A rotated token used again inside this window is a lost race between two tabs, not theft. */
	static final Duration REUSE_GRACE = Duration.ofSeconds(10);
	static final Duration RESET_TTL = Duration.ofMinutes(30);

	public record Session(String accessToken, String refreshToken, ShopperDocument shopper) {
	}

	private final ShopperRepository shoppers;
	private final ShopperRefreshTokenRepository refreshTokens;
	private final ShopperResetRepository resets;
	private final PasswordEncoder encoder;
	private final JwtTokenProvider jwt;
	private final TokenBlacklistService blacklist;
	private final SecurityProperties security;
	private final AuditService audit;
	private final MailService mail;
	private final AppProperties app;
	private final MongoTemplate mongo;
	private final WebhookService webhooks;

	public ShopperAuthService(ShopperRepository shoppers, ShopperRefreshTokenRepository refreshTokens,
			ShopperResetRepository resets, PasswordEncoder encoder, JwtTokenProvider jwt,
			TokenBlacklistService blacklist, SecurityProperties security, AuditService audit, MailService mail,
			AppProperties app, MongoTemplate mongo, WebhookService webhooks) {
		this.shoppers = shoppers;
		this.refreshTokens = refreshTokens;
		this.resets = resets;
		this.encoder = encoder;
		this.jwt = jwt;
		this.blacklist = blacklist;
		this.security = security;
		this.audit = audit;
		this.mail = mail;
		this.app = app;
		this.mongo = mongo;
		this.webhooks = webhooks;
	}

	public static String normalise(String email) {
		return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
	}

	// ------------------------------------------------------------------ U-01

	public ShopperDocument register(StoreDocument store, RegisterRequest in, String ip, String userAgent) {
		String storeId = store.getId();
		String email = normalise(in.email());
		if (shoppers.existsByStoreIdAndEmail(storeId, email)) {
			throw Issues.conflict(ErrorCode.EMAIL_TAKEN, "email", "An account with this e-mail already exists");
		}
		boolean optIn = Boolean.TRUE.equals(in.marketingOptIn());
		ShopperDocument shopper;
		try {
			shopper = shoppers.save(ShopperDocument.builder().storeId(storeId).email(email)
					.passwordHash(encoder.encode(in.password())).name(in.name().trim())
					.phone(blankToNull(in.phone())).marketingOptIn(optIn).build());
		} catch (DuplicateKeyException ex) {
			throw Issues.conflict(ErrorCode.EMAIL_TAKEN, "email", "An account with this e-mail already exists");
		}
		CustomerDocument customer = linkCustomer(shopper);
		shopper.setCustomerId(customer.getId());
		shoppers.save(shopper);
		audit.logEvent("SHOPPER", shopper.getId(), storeId, AuditAction.SHOPPER_REGISTERED, "shopper",
				shopper.getId(), null, ip, userAgent);
		webhooks.emit(storeId, "customer.created", Map.of("customerId", customer.getId(), "shopperId",
				shopper.getId()));
		return shopper;
	}

	/** Guest orders and the account meet on the customer row: same store, same e-mail. */
	private CustomerDocument linkCustomer(ShopperDocument shopper) {
		Instant now = Instant.now();
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				Update update = new Update().set("shopperId", shopper.getId()).set("updatedAt", now)
						.setOnInsert("name", shopper.getName()).setOnInsert("phone", shopper.getPhone())
						.setOnInsert("createdAt", now).setOnInsert("ordersCount", 0)
						.setOnInsert("totalSpent", BigDecimal.ZERO).setOnInsert("tags", new ArrayList<String>());
				if (shopper.isMarketingOptIn()) {
					update.set("marketingOptIn", true);
				} else {
					update.setOnInsert("marketingOptIn", false);
				}
				return mongo.findAndModify(Query.query(Criteria.where("storeId").is(shopper.getStoreId())
						.and("email").is(shopper.getEmail())), update,
						FindAndModifyOptions.options().upsert(true).returnNew(true), CustomerDocument.class);
			} catch (DuplicateKeyException ex) {
				// a guest order created the customer in parallel: the second pass finds it
			}
		}
		return mongo.findOne(Query.query(Criteria.where("storeId").is(shopper.getStoreId()).and("email")
				.is(shopper.getEmail())), CustomerDocument.class);
	}

	// ------------------------------------------------------------------ U-02

	public Session login(StoreDocument store, LoginRequest in, String ip, String userAgent) {
		ShopperDocument shopper = shoppers.findByStoreIdAndEmail(store.getId(), normalise(in.email()))
				.filter(s -> s.getAnonymisedAt() == null).orElseThrow(ShopperAuthService::badCredentials);
		unlockIfExpired(shopper);
		if (shopper.isLocked()) {
			audit.logEvent("SHOPPER", shopper.getId(), store.getId(), AuditAction.SHOPPER_LOGIN_FAILED, "shopper",
					shopper.getId(), Map.of("reason", "locked"), ip, userAgent);
			throw new ApiException(HttpStatus.LOCKED, ErrorCode.ACCOUNT_LOCKED, "Account is locked",
					secondsUntil(shopper.getLockExpiresAt()));
		}
		if (!encoder.matches(in.password(), shopper.getPasswordHash())) {
			int failed = shopper.getFailedAttempts() + 1;
			shopper.setFailedAttempts(failed);
			if (failed >= security.getMaxLoginAttempts()) {
				shopper.setLocked(true);
				shopper.setLockExpiresAt(Instant.now().plusSeconds(security.getLockDurationMinutes() * 60L));
			}
			shoppers.save(shopper);
			audit.logEvent("SHOPPER", shopper.getId(), store.getId(), AuditAction.SHOPPER_LOGIN_FAILED, "shopper",
					shopper.getId(), null, ip, userAgent);
			throw badCredentials();
		}
		shopper.setFailedAttempts(0);
		shopper.setLocked(false);
		shopper.setLockExpiresAt(null);
		shopper.setLastLoginAt(Instant.now());
		shoppers.save(shopper);
		audit.logEvent("SHOPPER", shopper.getId(), store.getId(), AuditAction.SHOPPER_LOGIN, "shopper",
				shopper.getId(), null, ip, userAgent);
		return issue(shopper, UUID.randomUUID().toString(), ip, userAgent);
	}

	private Session issue(ShopperDocument shopper, String family, String ip, String userAgent) {
		String access = jwt.generateShopperAccessToken(shopper.getId(), shopper.getEmail(), shopper.getStoreId());
		String refresh = jwt.generateShopperRefreshToken(shopper.getId(), shopper.getEmail(), shopper.getStoreId());
		refreshTokens.save(ShopperRefreshTokenDocument.builder().shopperId(shopper.getId())
				.storeId(shopper.getStoreId()).tokenHash(TokenHasher.sha256(refresh)).family(family).ip(ip)
				.userAgent(userAgent).createdAt(Instant.now()).expiresAt(jwt.getExpiration(refresh)).build());
		return new Session(access, refresh, shopper);
	}

	// ------------------------------------------------------------------ U-03 / U-04

	public Session refresh(StoreDocument store, String refreshToken, String ip, String userAgent) {
		if (refreshToken == null || refreshToken.isBlank()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Refresh token missing");
		}
		Claims claims;
		try {
			claims = jwt.parseClaims(refreshToken);
		} catch (JwtException | IllegalArgumentException ex) {
			throw invalidRefresh();
		}
		boolean audience = claims.getAudience() != null
				&& claims.getAudience().contains(JwtTokenProvider.shopperAudience(store.getId()));
		if (!"shopper-refresh".equals(claims.get("type", String.class)) || !audience) {
			throw invalidRefresh();
		}
		ShopperDocument shopper = shoppers.findByStoreIdAndId(store.getId(), claims.getSubject())
				.filter(s -> s.getAnonymisedAt() == null).orElseThrow(ShopperAuthService::invalidRefresh);
		ShopperRefreshTokenDocument stored = refreshTokens.findByTokenHash(TokenHasher.sha256(refreshToken))
				.filter(t -> shopper.getId().equals(t.getShopperId())).orElseThrow(ShopperAuthService::invalidRefresh);
		Instant now = Instant.now();
		if (stored.isRevoked()) {
			boolean race = stored.getRotatedAt() != null
					&& Duration.between(stored.getRotatedAt(), now).compareTo(REUSE_GRACE) <= 0;
			if (!race) {
				revokeFamily(shopper.getId(), stored.getFamily());
			}
			throw invalidRefresh();
		}
		stored.setRevoked(true);
		stored.setRotatedAt(now);
		refreshTokens.save(stored);
		return issue(shopper, stored.getFamily() == null ? UUID.randomUUID().toString() : stored.getFamily(), ip,
				userAgent);
	}

	public void logout(String accessToken, String refreshToken) {
		if (accessToken != null && !accessToken.isBlank()) {
			blacklist.blacklist(accessToken);
		}
		if (refreshToken != null && !refreshToken.isBlank()) {
			refreshTokens.findByTokenHash(TokenHasher.sha256(refreshToken))
					.ifPresent(t -> revokeFamily(t.getShopperId(), t.getFamily()));
		}
	}

	void revokeFamily(String shopperId, String family) {
		for (ShopperRefreshTokenDocument t : refreshTokens.findByShopperIdAndFamily(shopperId, family)) {
			if (!t.isRevoked()) {
				t.setRevoked(true);
				refreshTokens.save(t);
			}
		}
	}

	void revokeAll(String shopperId, String exceptFamily) {
		for (ShopperRefreshTokenDocument t : refreshTokens.findByShopperIdAndRevokedFalse(shopperId)) {
			if (exceptFamily == null || !exceptFamily.equals(t.getFamily())) {
				t.setRevoked(true);
				refreshTokens.save(t);
			}
		}
	}

	// ------------------------------------------------------------------ U-07 / U-08

	/** Never says whether the e-mail has an account. */
	public void forgotPassword(StoreDocument store, String rawEmail) {
		shoppers.findByStoreIdAndEmail(store.getId(), normalise(rawEmail)).filter(s -> s.getAnonymisedAt() == null)
				.ifPresent(shopper -> {
					resets.deleteAll(resets.findByShopperIdAndUsedAtIsNull(shopper.getId()));
					String raw = TokenHasher.newOpaqueToken();
					resets.save(ShopperResetDocument.builder().shopperId(shopper.getId()).storeId(store.getId())
							.tokenHash(TokenHasher.sha256(raw)).expiresAt(Instant.now().plus(RESET_TTL)).build());
					mail.sendShopperPasswordReset(shopper.getEmail(), store.getIdentity().getName(),
							app.getFrontendBaseUrl() + "/site/" + store.getId() + "/account/reset?token=" + raw);
				});
	}

	public void resetPassword(StoreDocument store, String token, String newPassword, String ip, String userAgent) {
		ShopperResetDocument reset = resets.findByTokenHash(TokenHasher.sha256(token))
				.filter(r -> store.getId().equals(r.getStoreId())).orElseThrow(ShopperAuthService::badResetToken);
		if (reset.getUsedAt() != null || reset.getExpiresAt().isBefore(Instant.now())) {
			throw badResetToken();
		}
		ShopperDocument shopper = shoppers.findByStoreIdAndId(store.getId(), reset.getShopperId())
				.filter(s -> s.getAnonymisedAt() == null).orElseThrow(ShopperAuthService::badResetToken);
		shopper.setPasswordHash(encoder.encode(newPassword));
		shopper.setFailedAttempts(0);
		shopper.setLocked(false);
		shopper.setLockExpiresAt(null);
		shoppers.save(shopper);
		reset.setUsedAt(Instant.now());
		resets.save(reset);
		revokeAll(shopper.getId(), null);
		audit.logEvent("SHOPPER", shopper.getId(), store.getId(), AuditAction.SHOPPER_PASSWORD_RESET, "shopper",
				shopper.getId(), null, ip, userAgent);
	}

	public void changePassword(StoreDocument store, String shopperId, ChangePasswordRequest in, String refreshCookie,
			String ip, String userAgent) {
		ShopperDocument shopper = shoppers.findByStoreIdAndId(store.getId(), shopperId).orElseThrow();
		if (!encoder.matches(in.currentPassword(), shopper.getPasswordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS,
					"The current password is wrong");
		}
		shopper.setPasswordHash(encoder.encode(in.newPassword()));
		shoppers.save(shopper);
		String keep = refreshCookie == null || refreshCookie.isBlank() ? null
				: refreshTokens.findByTokenHash(TokenHasher.sha256(refreshCookie)).map(t -> t.getFamily())
						.orElse(null);
		revokeAll(shopper.getId(), keep);
		audit.logEvent("SHOPPER", shopper.getId(), store.getId(), AuditAction.SHOPPER_PASSWORD_CHANGED, "shopper",
				shopper.getId(), null, ip, userAgent);
	}

	// ------------------------------------------------------------------ helpers

	private void unlockIfExpired(ShopperDocument shopper) {
		if (shopper.isLocked() && shopper.getLockExpiresAt() != null
				&& shopper.getLockExpiresAt().isBefore(Instant.now())) {
			shopper.setLocked(false);
			shopper.setFailedAttempts(0);
			shopper.setLockExpiresAt(null);
			shoppers.save(shopper);
		}
	}

	private static Long secondsUntil(Instant instant) {
		return instant == null ? null : Math.max(1, Duration.between(Instant.now(), instant).toSeconds());
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	private static ApiException badCredentials() {
		return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS, "Invalid credentials");
	}

	private static ApiException invalidRefresh() {
		return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Invalid refresh token");
	}

	private static ApiException badResetToken() {
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
				"This reset link is invalid or has expired");
	}

	/** Used by the account service to list the shopper's sessions' families; kept package-private. */
	List<ShopperRefreshTokenDocument> sessions(String shopperId) {
		return refreshTokens.findByShopperIdAndRevokedFalse(shopperId);
	}
}
