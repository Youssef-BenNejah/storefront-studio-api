package com.attia.advanced_auth_api.service;

/** Outbound e-mail seam. The only implementation for now logs the message; a real SMTP sender replaces it later. */
public interface MailService {
	void sendPasswordReset(String to, String link);

	void sendEmailVerification(String to, String link);

	/** R-11: an invitation to join a store's team. {@code link} carries the single-use token. */
	void sendTeamInvitation(String to, String storeName, String role, String link);

	/** Order confirmation for the shopper (also used for "resend" and status changes: {@code subject} says which). */
	void sendOrderMail(String to, String subject, String body);

	/** I-04: where to sign in to a new store. Never contains a password. */
	void sendStoreAccess(String to, String storeName, String storeUrl, String adminUrl);

	/** U-07: the link a shopper uses to choose a new password for a store's account. */
	void sendShopperPasswordReset(String to, String storeName, String link);

	/** T-50: double opt-in. The subscription only starts once the link is opened. */
	void sendNewsletterConfirmation(String to, String storeName, String link);

	/** T-52: a message from the storefront contact form, for {@code settings.notificationEmail}. */
	void sendContactMessage(String to, String storeName, String fromName, String fromEmail, String message);

	/** T-55: the product the shopper asked about is available again. */
	void sendStockAlert(String to, String storeName, String productTitle, String link);
}
