package com.attia.advanced_auth_api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.dto.SessionResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.repository.RefreshTokenRepository;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {
	@Mock
	private RefreshTokenRepository repository;
	@Mock
	private AuditService auditService;

	private SessionService service;

	@BeforeEach
	void setUp() {
		service = new SessionService(repository, auditService);
	}

	private RefreshTokenDocument token(String id, String family, String raw, Instant lastUsed) {
		return RefreshTokenDocument.builder().id(id).userId("user-1").family(family)
				.tokenHash(TokenHasher.sha256(raw)).ip("1.2.3.4")
				.userAgent("Mozilla/5.0 (Windows NT 10.0) Chrome/120.0 Safari/537.36")
				.sessionStartedAt(Instant.parse("2026-03-01T00:00:00Z")).lastUsedAt(lastUsed)
				.expiresAt(Instant.now().plusSeconds(3600)).revoked(false).build();
	}

	@Test
	void list_marksTheCallersSessionAsCurrent_newestFirst() {
		RefreshTokenDocument mine = token("t1", "fam-a", "mine", Instant.parse("2026-03-02T00:00:00Z"));
		RefreshTokenDocument other = token("t2", "fam-b", "other", Instant.parse("2026-03-03T00:00:00Z"));
		when(repository.findByUserIdAndRevokedFalse("user-1")).thenReturn(List.of(mine, other));
		when(repository.findByTokenHash(TokenHasher.sha256("mine"))).thenReturn(Optional.of(mine));

		List<SessionResponse> sessions = service.list("user-1", "mine");

		assertThat(sessions).extracting(SessionResponse::getId).containsExactly("fam-b", "fam-a");
		assertThat(sessions).extracting(SessionResponse::isCurrent).containsExactly(false, true);
		assertThat(sessions.get(0).getDeviceLabel()).isEqualTo("Chrome on Windows");
	}

	@Test
	void list_skipsExpiredTokens_andWorksWithoutCookie() {
		RefreshTokenDocument expired = token("t1", "fam-a", "x", Instant.now());
		expired.setExpiresAt(Instant.now().minusSeconds(5));
		when(repository.findByUserIdAndRevokedFalse("user-1")).thenReturn(List.of(expired));

		assertThat(service.list("user-1", null)).isEmpty();
	}

	@Test
	void revoke_revokesTheWholeFamily_andAudits() {
		RefreshTokenDocument a = token("t1", "fam-a", "a", Instant.now());
		when(repository.findByUserIdAndFamily("user-1", "fam-a")).thenReturn(List.of(a));

		service.revoke("user-1", "fam-a", "1.2.3.4", "agent");

		assertThat(a.isRevoked()).isTrue();
		verify(repository).saveAll(List.of(a));
		verify(auditService).log("user-1", AuditAction.SESSION_REVOKED, "1.2.3.4", "agent");
	}

	@Test
	void revoke_unknownOrForeignSession_is404() {
		when(repository.findByUserIdAndFamily("user-1", "nope")).thenReturn(List.of());
		RefreshTokenDocument foreign = token("t9", "fam-z", "z", Instant.now());
		foreign.setUserId("someone-else");
		when(repository.findById("nope")).thenReturn(Optional.of(foreign));

		assertThatThrownBy(() -> service.revoke("user-1", "nope", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
		verify(auditService, never()).log(any(), any(), any(), any());
		verify(repository, never()).saveAll(anyList());
	}

	@Test
	void revokeOthers_keepsTheCurrentFamily() {
		RefreshTokenDocument mine = token("t1", "fam-a", "mine", Instant.now());
		RefreshTokenDocument other = token("t2", "fam-b", "other", Instant.now());
		when(repository.findByTokenHash(TokenHasher.sha256("mine"))).thenReturn(Optional.of(mine));
		when(repository.findByUserIdAndRevokedFalse("user-1")).thenReturn(List.of(mine, other));

		service.revokeOthers("user-1", "mine");

		assertThat(mine.isRevoked()).isFalse();
		assertThat(other.isRevoked()).isTrue();
	}

	@Test
	void revokeOthers_withoutCookie_revokesEverything() {
		RefreshTokenDocument a = token("t1", "fam-a", "a", Instant.now());
		when(repository.findByUserIdAndRevokedFalse("user-1")).thenReturn(List.of(a));

		service.revokeOthers("user-1", null);

		assertThat(a.isRevoked()).isTrue();
	}

	@Test
	void revokeAllOf_revokesEveryActiveToken_andSkipsSaveWhenNothingToDo() {
		RefreshTokenDocument a = token("t1", "fam-a", "a", Instant.now());
		RefreshTokenDocument b = token("t2", "fam-b", "b", Instant.now());
		when(repository.findByUserIdAndRevokedFalse("user-1")).thenReturn(List.of(a, b));
		when(repository.findByUserIdAndRevokedFalse("user-2")).thenReturn(List.of());

		service.revokeAllOf("user-1");
		service.revokeAllOf("user-2");

		assertThat(a.isRevoked()).isTrue();
		assertThat(b.isRevoked()).isTrue();
		verify(repository, times(1)).saveAll(anyList());
	}

	@Test
	void deviceLabel_coversCommonAgents() {
		assertThat(SessionService.deviceLabel(null)).isEqualTo("Unknown device");
		assertThat(SessionService.deviceLabel("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15) Firefox/121.0"))
				.isEqualTo("Firefox on macOS");
		assertThat(SessionService.deviceLabel("PostmanRuntime/7.36")).isEqualTo("Unknown device");
	}
}
