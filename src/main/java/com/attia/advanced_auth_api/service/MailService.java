package com.attia.advanced_auth_api.service;

/** Outbound e-mail seam. The only implementation for now logs the message; a real SMTP sender replaces it later. */
public interface MailService {
	void sendPasswordReset(String to, String link);

	void sendEmailVerification(String to, String link);
}
