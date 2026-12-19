package com.attia.advanced_auth_api.shopper;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.service.TokenBlacklistService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Turns the bearer token of a storefront request into the shopper behind it. A shopper token is only valid for the
 * store it was issued for (claim {@code aud = shopper:<storeId>}); a platform token, a token of another store or a
 * refresh token is answered with 401 (BACKEND-API.md 9.3).
 */
@Component
public class ShopperSession {
	public record Principal(String shopperId, String storeId, String email) {
	}

	private final JwtTokenProvider jwt;
	private final TokenBlacklistService blacklist;
	private final ShopperRepository shoppers;

	public ShopperSession(JwtTokenProvider jwt, TokenBlacklistService blacklist, ShopperRepository shoppers) {
		this.jwt = jwt;
		this.blacklist = blacklist;
		this.shoppers = shoppers;
	}

	/** Empty for an anonymous request; a token that is present but wrong is a 401, not "anonymous". */
	public Optional<Principal> optional(HttpServletRequest request, StoreDocument store) {
		String header = request.getHeader("Authorization");
		if (header == null || header.isBlank()) {
			return Optional.empty();
		}
		return Optional.of(authenticate(header, store));
	}

	public Principal require(HttpServletRequest request, StoreDocument store) {
		String header = request.getHeader("Authorization");
		if (header == null || header.isBlank()) {
			throw unauthenticated(ErrorCode.UNAUTHENTICATED, "Sign in to your account first");
		}
		return authenticate(header, store);
	}

	public static String bearer(HttpServletRequest request) {
		String header = request.getHeader("Authorization");
		return header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
	}

	private Principal authenticate(String header, StoreDocument store) {
		if (!header.startsWith("Bearer ")) {
			throw unauthenticated(ErrorCode.TOKEN_INVALID, "Invalid token");
		}
		String token = header.substring(7);
		Claims claims;
		try {
			claims = jwt.parseClaims(token);
		} catch (ExpiredJwtException ex) {
			throw unauthenticated(ErrorCode.TOKEN_EXPIRED, "The session expired");
		} catch (JwtException | IllegalArgumentException ex) {
			throw unauthenticated(ErrorCode.TOKEN_INVALID, "Invalid token");
		}
		boolean audience = claims.getAudience() != null
				&& claims.getAudience().contains(JwtTokenProvider.shopperAudience(store.getId()));
		if (!"shopper-access".equals(claims.get("type", String.class)) || !audience || blacklist.isBlacklisted(token)) {
			throw unauthenticated(ErrorCode.TOKEN_INVALID, "This token is not valid for this store");
		}
		ShopperDocument shopper = shoppers.findByStoreIdAndId(store.getId(), claims.getSubject())
				.filter(s -> s.getAnonymisedAt() == null)
				.orElseThrow(() -> unauthenticated(ErrorCode.TOKEN_INVALID, "This account no longer exists"));
		return new Principal(shopper.getId(), store.getId(), shopper.getEmail());
	}

	private static ApiException unauthenticated(String code, String message) {
		return new ApiException(HttpStatus.UNAUTHORIZED, code, message);
	}
}
