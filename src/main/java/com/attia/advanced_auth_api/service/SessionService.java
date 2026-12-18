package com.attia.advanced_auth_api.service;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.dto.SessionResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.RefreshTokenRepository;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Login sessions. A session is a refresh-token <em>family</em>: every rotation keeps the family, so the id the
 * client sees is stable for the life of the login.
 */
@Service
public class SessionService {
	private final RefreshTokenRepository refreshTokenRepository;
	private final AuditService auditService;

	public SessionService(RefreshTokenRepository refreshTokenRepository, AuditService auditService) {
		this.refreshTokenRepository = refreshTokenRepository;
		this.auditService = auditService;
	}

	public List<SessionResponse> list(String userId, String currentRefreshToken) {
		String currentFamily = familyOf(userId, currentRefreshToken).orElse(null);
		Instant now = Instant.now();
		return refreshTokenRepository.findByUserIdAndRevokedFalse(userId).stream()
				.filter(token -> token.getExpiresAt() == null || token.getExpiresAt().isAfter(now))
				.map(token -> toResponse(token, currentFamily))
				.sorted(Comparator.comparing(SessionResponse::getLastUsedAt,
						Comparator.nullsLast(Comparator.reverseOrder())))
				.toList();
	}

	public void revoke(String userId, String sessionId, String ip, String userAgent) {
		List<RefreshTokenDocument> tokens = refreshTokenRepository.findByUserIdAndFamily(userId, sessionId);
		if (tokens.isEmpty()) {
			// sessions created before families existed are addressed by their token id
			tokens = refreshTokenRepository.findById(sessionId)
					.filter(token -> userId.equals(token.getUserId()))
					.map(List::of)
					.orElse(List.of());
		}
		if (tokens.isEmpty()) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Session not found");
		}
		revokeAll(tokens);
		auditService.log(userId, AuditAction.SESSION_REVOKED, ip, userAgent);
	}

	/** Revokes every session of the user except the one the given refresh token belongs to. */
	public void revokeOthers(String userId, String currentRefreshToken) {
		String keep = familyOf(userId, currentRefreshToken).orElse(null);
		List<RefreshTokenDocument> others = refreshTokenRepository.findByUserIdAndRevokedFalse(userId).stream()
				.filter(token -> keep == null || !keep.equals(sessionIdOf(token)))
				.toList();
		revokeAll(others);
	}

	public void revokeAllOf(String userId) {
		revokeAll(refreshTokenRepository.findByUserIdAndRevokedFalse(userId));
	}

	public void revokeFamily(String userId, String family) {
		if (family == null) {
			return;
		}
		revokeAll(refreshTokenRepository.findByUserIdAndFamily(userId, family));
	}

	/** The session id the given raw refresh token belongs to, if it is one of this user's. */
	public Optional<String> familyOf(String userId, String refreshToken) {
		if (refreshToken == null || refreshToken.isBlank()) {
			return Optional.empty();
		}
		return refreshTokenRepository.findByTokenHash(TokenHasher.sha256(refreshToken))
				.filter(token -> userId.equals(token.getUserId()))
				.map(this::sessionIdOf);
	}

	String sessionIdOf(RefreshTokenDocument token) {
		return token.getFamily() != null ? token.getFamily() : token.getId();
	}

	private void revokeAll(List<RefreshTokenDocument> tokens) {
		List<RefreshTokenDocument> toSave = tokens.stream().filter(token -> !token.isRevoked()).toList();
		toSave.forEach(token -> token.setRevoked(true));
		if (!toSave.isEmpty()) {
			refreshTokenRepository.saveAll(toSave);
		}
	}

	private SessionResponse toResponse(RefreshTokenDocument token, String currentFamily) {
		String id = sessionIdOf(token);
		return SessionResponse.builder()
				.id(id)
				.ip(token.getIp())
				.userAgent(token.getUserAgent())
				.deviceLabel(deviceLabel(token.getUserAgent()))
				.createdAt(token.getSessionStartedAt() != null ? token.getSessionStartedAt() : token.getCreatedAt())
				.lastUsedAt(token.getLastUsedAt() != null ? token.getLastUsedAt() : token.getCreatedAt())
				.current(id.equals(currentFamily))
				.build();
	}

	static String deviceLabel(String userAgent) {
		if (userAgent == null || userAgent.isBlank()) {
			return "Unknown device";
		}
		String browser = userAgent.contains("Edg/") ? "Edge"
				: userAgent.contains("OPR/") ? "Opera"
				: userAgent.contains("Firefox/") ? "Firefox"
				: userAgent.contains("Chrome/") ? "Chrome"
				: userAgent.contains("Safari/") ? "Safari"
				: null;
		String os = userAgent.contains("Windows") ? "Windows"
				: userAgent.contains("Android") ? "Android"
				: userAgent.contains("iPhone") || userAgent.contains("iPad") ? "iOS"
				: userAgent.contains("Mac OS X") ? "macOS"
				: userAgent.contains("Linux") ? "Linux"
				: null;
		if (browser == null && os == null) {
			return "Unknown device";
		}
		if (browser == null) {
			return os;
		}
		return os == null ? browser : browser + " on " + os;
	}
}
