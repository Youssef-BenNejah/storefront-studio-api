package com.attia.advanced_auth_api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.PasswordResetDocument;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.PasswordResetRepository;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Instant;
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

@ExtendWith(MockitoExtension.class)
class PasswordServiceTest {
	@Mock
	private UserRepository userRepository;
	@Mock
	private PasswordResetRepository resetRepository;
	@Mock
	private PasswordEncoder passwordEncoder;
	@Mock
	private MailService mailService;
	@Mock
	private SessionService sessionService;
	@Mock
	private AuditService auditService;

	private PasswordService passwordService;

	@BeforeEach
	void setUp() {
		AppProperties props = new AppProperties();
		props.setFrontendBaseUrl("http://localhost:8081");
		props.setPasswordResetTtlMinutes(30);
		passwordService = new PasswordService(userRepository, resetRepository, passwordEncoder, mailService,
				sessionService, props, auditService);
	}

	private UserDocument user() {
		return UserDocument.builder().id("user-1").email("test@example.com").passwordHash("old-hash")
				.role(Role.USER).enabled(true).failedAttempts(3).locked(true)
				.lockExpiresAt(Instant.now().plusSeconds(60)).build();
	}

	@Test
	void forgotPassword_unknownEmail_isSilent_noEnumeration() {
		when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

		passwordService.forgotPassword("Ghost@Example.com", "1.2.3.4", "agent");

		verifyNoInteractions(mailService, resetRepository, auditService);
	}

	@Test
	void forgotPassword_disabledAccount_sendsNothing() {
		UserDocument disabled = user();
		disabled.setEnabled(false);
		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(disabled));

		passwordService.forgotPassword("test@example.com", "1.2.3.4", "agent");

		verifyNoInteractions(mailService, resetRepository);
	}

	@Test
	void forgotPassword_knownEmail_storesOnlyTheHash_andMailsTheRawToken() {
		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user()));
		when(resetRepository.findByUserIdAndUsedAtIsNull("user-1")).thenReturn(List.of());

		passwordService.forgotPassword("test@example.com", "1.2.3.4", "agent");

		ArgumentCaptor<PasswordResetDocument> saved = ArgumentCaptor.forClass(PasswordResetDocument.class);
		verify(resetRepository).save(saved.capture());
		ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendPasswordReset(eq("test@example.com"), link.capture());
		assertThat(link.getValue()).startsWith("http://localhost:8081/reset-password?token=");
		String raw = link.getValue().substring(link.getValue().indexOf("token=") + 6);
		assertThat(saved.getValue().getTokenHash()).isEqualTo(TokenHasher.sha256(raw)).isNotEqualTo(raw);
		assertThat(saved.getValue().getExpiresAt()).isAfter(Instant.now().plusSeconds(25 * 60));
		verify(auditService).log("user-1", AuditAction.PASSWORD_RESET_REQUESTED, "1.2.3.4", "agent");
	}

	@Test
	void forgotPassword_discardsEarlierUnusedLinks() {
		PasswordResetDocument older = PasswordResetDocument.builder().id("old").userId("user-1").build();
		when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user()));
		when(resetRepository.findByUserIdAndUsedAtIsNull("user-1")).thenReturn(List.of(older));

		passwordService.forgotPassword("test@example.com", "1.2.3.4", "agent");

		verify(resetRepository).deleteAll(List.of(older));
	}

	@Test
	void resetPassword_success_changesHash_unlocks_marksUsed_andRevokesAllSessions() {
		PasswordResetDocument doc = PasswordResetDocument.builder().id("r1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().plusSeconds(600)).build();
		UserDocument user = user();
		when(resetRepository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(doc));
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(passwordEncoder.encode("New1!password")).thenReturn("new-hash");

		passwordService.resetPassword("raw", "New1!password", "1.2.3.4", "agent");

		assertThat(user.getPasswordHash()).isEqualTo("new-hash");
		assertThat(user.isLocked()).isFalse();
		assertThat(user.getFailedAttempts()).isZero();
		assertThat(doc.getUsedAt()).isNotNull();
		verify(sessionService).revokeAllOf("user-1");
		verify(auditService).log("user-1", AuditAction.PASSWORD_RESET, "1.2.3.4", "agent");
	}

	@Test
	void resetPassword_expiredToken_is410TokenExpired() {
		PasswordResetDocument doc = PasswordResetDocument.builder().id("r1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().minusSeconds(1)).build();
		when(resetRepository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(doc));

		assertThatThrownBy(() -> passwordService.resetPassword("raw", "New1!password", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.GONE);
					assertThat(ex.getCode()).isEqualTo(ErrorCode.TOKEN_EXPIRED);
				});
		verify(sessionService, never()).revokeAllOf(anyString());
		verify(userRepository, never()).save(any());
	}

	@Test
	void resetPassword_usedToken_cannotBeReused() {
		PasswordResetDocument used = PasswordResetDocument.builder().id("r1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().plusSeconds(600))
				.usedAt(Instant.now()).build();
		when(resetRepository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(used));

		assertThatThrownBy(() -> passwordService.resetPassword("raw", "New1!password", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
					assertThat(ex.getCode()).isEqualTo(ErrorCode.TOKEN_INVALID);
				});
		verify(userRepository, never()).save(any());
	}

	@Test
	void resetPassword_unknownToken_is400() {
		when(resetRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> passwordService.resetPassword("nope", "New1!password", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.TOKEN_INVALID));
	}

	@Test
	void changePassword_success_revokesOtherSessions_keepingTheCurrentOne() {
		UserDocument user = user();
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));
		when(passwordEncoder.matches("Cur1!password", "old-hash")).thenReturn(true);
		when(passwordEncoder.matches("New1!password", "old-hash")).thenReturn(false);
		when(passwordEncoder.encode("New1!password")).thenReturn("new-hash");

		passwordService.changePassword("user-1", "Cur1!password", "New1!password", "cookie-token", "1.2.3.4", "agent");

		assertThat(user.getPasswordHash()).isEqualTo("new-hash");
		verify(sessionService).revokeOthers("user-1", "cookie-token");
		verify(sessionService, never()).revokeAllOf(anyString());
		verify(auditService).log("user-1", AuditAction.PASSWORD_CHANGED, "1.2.3.4", "agent");
	}

	@Test
	void changePassword_wrongCurrent_is400WithFieldError_not401() {
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user()));
		when(passwordEncoder.matches("bad", "old-hash")).thenReturn(false);

		assertThatThrownBy(() -> passwordService.changePassword("user-1", "bad", "New1!password", null, "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
					assertThat(ex.getErrors()).extracting("field").containsExactly("currentPassword");
				});
		verify(sessionService, never()).revokeOthers(anyString(), any());
	}

	@Test
	void changePassword_sameAsCurrent_isRejected() {
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user()));
		when(passwordEncoder.matches("Cur1!password", "old-hash")).thenReturn(true);

		assertThatThrownBy(() -> passwordService.changePassword("user-1", "Cur1!password", "Cur1!password", null, "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getErrors()).extracting("field").containsExactly("newPassword"));
	}
}
