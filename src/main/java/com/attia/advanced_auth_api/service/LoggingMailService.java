package com.attia.advanced_auth_api.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import com.attia.advanced_auth_api.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Console "mail sender": writes the link to the log. In dev it also keeps the last messages in memory so
 * {@code DevMailController} and the Postman collection can read them.
 */
@Service
@Slf4j
public class LoggingMailService implements MailService {
	private static final int MAX_KEPT = 50;

	/** A message captured for the dev outbox. */
	public record SentMail(String to, String kind, String link) {
	}

	private final List<SentMail> outbox = Collections.synchronizedList(new ArrayList<>());
	private final AppProperties appProperties;

	public LoggingMailService(AppProperties appProperties) {
		this.appProperties = appProperties;
	}

	@Override
	public void sendPasswordReset(String to, String link) {
		log.info("[MAIL] password reset for {}: {}", to, link);
		keep(new SentMail(to, "password-reset", link));
	}

	@Override
	public void sendEmailVerification(String to, String link) {
		log.info("[MAIL] e-mail verification for {}: {}", to, link);
		keep(new SentMail(to, "email-verification", link));
	}

	@Override
	public void sendTeamInvitation(String to, String storeName, String role, String link) {
		log.info("[MAIL] team invitation for {} to {} as {}: {}", to, storeName, role, link);
		keep(new SentMail(to, "team-invitation", link));
	}

	@Override
	public void sendOrderMail(String to, String subject, String body) {
		log.info("[MAIL] order mail for {}: {}", to, subject);
		keep(new SentMail(to, "order", subject + " | " + body));
	}

	@Override
	public void sendStoreAccess(String to, String storeName, String storeUrl, String adminUrl) {
		log.info("[MAIL] store access for {}: {} (admin {})", to, storeName, adminUrl);
		keep(new SentMail(to, "store-access", adminUrl));
	}

	@Override
	public void sendShopperPasswordReset(String to, String storeName, String link) {
		log.info("[MAIL] shopper password reset for {} at {}: {}", to, storeName, link);
		keep(new SentMail(to, "shopper-password-reset", link));
	}

	@Override
	public void sendNewsletterConfirmation(String to, String storeName, String link) {
		log.info("[MAIL] newsletter confirmation for {} at {}: {}", to, storeName, link);
		keep(new SentMail(to, "newsletter-confirmation", link));
	}

	@Override
	public void sendContactMessage(String to, String storeName, String fromName, String fromEmail, String message) {
		log.info("[MAIL] contact message for {} at {} from {}", to, storeName, fromEmail);
		keep(new SentMail(to, "contact", fromName + " <" + fromEmail + ">: " + message));
	}

	@Override
	public void sendStockAlert(String to, String storeName, String productTitle, String link) {
		log.info("[MAIL] stock alert for {} at {}: {}", to, storeName, productTitle);
		keep(new SentMail(to, "stock-alert", link));
	}

	public Optional<SentMail> latest(String to, String kind) {
		synchronized (outbox) {
			for (int i = outbox.size() - 1; i >= 0; i--) {
				SentMail mail = outbox.get(i);
				if (mail.to().equalsIgnoreCase(to) && mail.kind().equals(kind)) {
					return Optional.of(mail);
				}
			}
		}
		return Optional.empty();
	}

	private void keep(SentMail mail) {
		if (!appProperties.isDev()) {
			return;
		}
		outbox.add(mail);
		synchronized (outbox) {
			while (outbox.size() > MAX_KEPT) {
				outbox.remove(0);
			}
		}
	}
}
