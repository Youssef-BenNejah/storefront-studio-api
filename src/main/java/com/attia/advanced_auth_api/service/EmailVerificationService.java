package com.attia.advanced_auth_api.service;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.EmailVerificationDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.EmailVerificationRepository;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class EmailVerificationService {
	private final EmailVerificationRepository repository;
	private final UserRepository userRepository;
	private final MailService mailService;
	private final AppProperties appProperties;
	private final AuditService auditService;

	public EmailVerificationService(
			EmailVerificationRepository repository,
			UserRepository userRepository,
			MailService mailService,
			AppProperties appProperties,
			AuditService auditService) {
		this.repository = repository;
		this.userRepository = userRepository;
		this.mailService = mailService;
		this.appProperties = appProperties;
		this.auditService = auditService;
	}

	/** Invalidates earlier unused links of the user, stores a fresh hashed token and "sends" the link. */
	public void issueAndSend(UserDocument user) {
		repository.deleteAll(repository.findByUserIdAndUsedAtIsNull(user.getId()));
		String raw = TokenHasher.newOpaqueToken();
		repository.save(EmailVerificationDocument.builder()
				.userId(user.getId())
				.tokenHash(TokenHasher.sha256(raw))
				.expiresAt(Instant.now().plus(Duration.ofHours(appProperties.getEmailVerificationTtlHours())))
				.build());
		mailService.sendEmailVerification(user.getEmail(),
				appProperties.getFrontendBaseUrl() + "/verify-email?token=" + raw);
	}

	public void resend(String userId) {
		UserDocument user = userRepository.findById(userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "User not found"));
		if (user.isEmailVerified()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Email already verified");
		}
		issueAndSend(user);
	}

	public void verify(String token, String ip, String userAgent) {
		EmailVerificationDocument doc = repository.findByTokenHash(TokenHasher.sha256(token))
				.filter(found -> found.getUsedAt() == null)
				.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
						"Verification link is invalid or was already used"));
		if (doc.getExpiresAt().isBefore(Instant.now())) {
			throw new ApiException(HttpStatus.GONE, ErrorCode.TOKEN_EXPIRED, "Verification link has expired");
		}
		UserDocument user = userRepository.findById(doc.getUserId())
				.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
						"Verification link is invalid or was already used"));
		user.setEmailVerified(true);
		if (appProperties.isAdminEmail(user.getEmail())) {
			user.setRole(com.attia.advanced_auth_api.document.Role.ADMIN);
		}
		userRepository.save(user);
		doc.setUsedAt(Instant.now());
		repository.save(doc);
		auditService.log(user.getId(), AuditAction.EMAIL_VERIFIED, ip, userAgent);
	}
}
