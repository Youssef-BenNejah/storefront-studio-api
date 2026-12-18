package com.attia.advanced_auth_api.service;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.PasswordResetDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.repository.PasswordResetRepository;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class PasswordService {
	private final UserRepository userRepository;
	private final PasswordResetRepository resetRepository;
	private final PasswordEncoder passwordEncoder;
	private final MailService mailService;
	private final SessionService sessionService;
	private final AppProperties appProperties;
	private final AuditService auditService;

	public PasswordService(
			UserRepository userRepository,
			PasswordResetRepository resetRepository,
			PasswordEncoder passwordEncoder,
			MailService mailService,
			SessionService sessionService,
			AppProperties appProperties,
			AuditService auditService) {
		this.userRepository = userRepository;
		this.resetRepository = resetRepository;
		this.passwordEncoder = passwordEncoder;
		this.mailService = mailService;
		this.sessionService = sessionService;
		this.appProperties = appProperties;
		this.auditService = auditService;
	}

	/** Never reveals whether the e-mail exists: the caller always answers 202. */
	public void forgotPassword(String email, String ip, String userAgent) {
		userRepository.findByEmail(email.trim().toLowerCase())
				.filter(UserDocument::isEnabled)
				.ifPresent(user -> {
					resetRepository.deleteAll(resetRepository.findByUserIdAndUsedAtIsNull(user.getId()));
					String raw = TokenHasher.newOpaqueToken();
					resetRepository.save(PasswordResetDocument.builder()
							.userId(user.getId())
							.tokenHash(TokenHasher.sha256(raw))
							.expiresAt(Instant.now().plus(Duration.ofMinutes(appProperties.getPasswordResetTtlMinutes())))
							.build());
					mailService.sendPasswordReset(user.getEmail(),
							appProperties.getFrontendBaseUrl() + "/reset-password?token=" + raw);
					auditService.log(user.getId(), AuditAction.PASSWORD_RESET_REQUESTED, ip, userAgent);
				});
	}

	public void resetPassword(String token, String newPassword, String ip, String userAgent) {
		PasswordResetDocument doc = resetRepository.findByTokenHash(TokenHasher.sha256(token))
				.filter(found -> found.getUsedAt() == null)
				.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
						"Reset link is invalid or was already used"));
		if (doc.getExpiresAt().isBefore(Instant.now())) {
			throw new ApiException(HttpStatus.GONE, ErrorCode.TOKEN_EXPIRED, "Reset link has expired");
		}
		UserDocument user = userRepository.findById(doc.getUserId())
				.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
						"Reset link is invalid or was already used"));
		user.setPasswordHash(passwordEncoder.encode(newPassword));
		user.setFailedAttempts(0);
		user.setLocked(false);
		user.setLockExpiresAt(null);
		userRepository.save(user);
		doc.setUsedAt(Instant.now());
		resetRepository.save(doc);
		sessionService.revokeAllOf(user.getId());
		auditService.log(user.getId(), AuditAction.PASSWORD_RESET, ip, userAgent);
	}

	public void changePassword(String userId, String currentPassword, String newPassword,
			String currentRefreshToken, String ip, String userAgent) {
		UserDocument user = userRepository.findById(userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "User not found"));
		// 400, not 401: a 401 would make the client run its refresh-and-retry loop
		if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"currentPassword: Current password is incorrect",
					List.of(new FieldIssue("currentPassword", "Current password is incorrect")));
		}
		if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"newPassword: New password must differ from the current one",
					List.of(new FieldIssue("newPassword", "New password must differ from the current one")));
		}
		user.setPasswordHash(passwordEncoder.encode(newPassword));
		userRepository.save(user);
		sessionService.revokeOthers(userId, currentRefreshToken);
		auditService.log(userId, AuditAction.PASSWORD_CHANGED, ip, userAgent);
	}
}
