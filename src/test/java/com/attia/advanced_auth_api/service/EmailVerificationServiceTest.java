package com.attia.advanced_auth_api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.EmailVerificationDocument;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.EmailVerificationRepository;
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

@ExtendWith(MockitoExtension.class)
class EmailVerificationServiceTest {
	@Mock
	private EmailVerificationRepository repository;
	@Mock
	private UserRepository userRepository;
	@Mock
	private MailService mailService;
	@Mock
	private AuditService auditService;

	private EmailVerificationService service;

	@BeforeEach
	void setUp() {
		AppProperties props = new AppProperties();
		props.setFrontendBaseUrl("http://localhost:8081");
		props.setEmailVerificationTtlHours(24);
		service = new EmailVerificationService(repository, userRepository, mailService, props, auditService);
	}

	private UserDocument user(boolean verified) {
		return UserDocument.builder().id("user-1").email("test@example.com").role(Role.USER)
				.emailVerified(verified).build();
	}

	@Test
	void issueAndSend_storesHash_andMailsLink() {
		when(repository.findByUserIdAndUsedAtIsNull("user-1")).thenReturn(List.of());

		service.issueAndSend(user(false));

		ArgumentCaptor<EmailVerificationDocument> saved = ArgumentCaptor.forClass(EmailVerificationDocument.class);
		verify(repository).save(saved.capture());
		ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
		verify(mailService).sendEmailVerification(eq("test@example.com"), link.capture());
		String raw = link.getValue().substring(link.getValue().indexOf("token=") + 6);
		assertThat(link.getValue()).startsWith("http://localhost:8081/verify-email?token=");
		assertThat(saved.getValue().getTokenHash()).isEqualTo(TokenHasher.sha256(raw));
		assertThat(saved.getValue().getExpiresAt()).isAfter(Instant.now().plusSeconds(23 * 3600));
	}

	@Test
	void verify_success_marksUserVerified_andTokenUsed() {
		EmailVerificationDocument doc = EmailVerificationDocument.builder().id("v1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().plusSeconds(60)).build();
		UserDocument user = user(false);
		when(repository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(doc));
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user));

		service.verify("raw", "1.2.3.4", "agent");

		assertThat(user.isEmailVerified()).isTrue();
		assertThat(doc.getUsedAt()).isNotNull();
		verify(auditService).log("user-1", AuditAction.EMAIL_VERIFIED, "1.2.3.4", "agent");
	}

	@Test
	void verify_isSingleUse() {
		EmailVerificationDocument used = EmailVerificationDocument.builder().id("v1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().plusSeconds(60))
				.usedAt(Instant.now()).build();
		when(repository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(used));

		assertThatThrownBy(() -> service.verify("raw", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getCode()).isEqualTo(ErrorCode.TOKEN_INVALID));
		verify(userRepository, never()).save(any());
	}

	@Test
	void verify_expired_is410() {
		EmailVerificationDocument doc = EmailVerificationDocument.builder().id("v1").userId("user-1")
				.tokenHash(TokenHasher.sha256("raw")).expiresAt(Instant.now().minusSeconds(1)).build();
		when(repository.findByTokenHash(TokenHasher.sha256("raw"))).thenReturn(Optional.of(doc));

		assertThatThrownBy(() -> service.verify("raw", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class, ex -> {
					assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.GONE);
					assertThat(ex.getCode()).isEqualTo(ErrorCode.TOKEN_EXPIRED);
				});
	}

	@Test
	void verify_unknownToken_is400() {
		when(repository.findByTokenHash(anyString())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.verify("nope", "ip", "ua"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
	}

	@Test
	void resend_alreadyVerified_is409() {
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user(true)));

		assertThatThrownBy(() -> service.resend("user-1"))
				.isInstanceOfSatisfying(ApiException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
		verify(mailService, never()).sendEmailVerification(anyString(), anyString());
	}

	@Test
	void resend_unverified_sendsAFreshLink() {
		when(userRepository.findById("user-1")).thenReturn(Optional.of(user(false)));
		when(repository.findByUserIdAndUsedAtIsNull("user-1")).thenReturn(List.of());

		service.resend("user-1");

		verify(mailService).sendEmailVerification(eq("test@example.com"), anyString());
	}
}
