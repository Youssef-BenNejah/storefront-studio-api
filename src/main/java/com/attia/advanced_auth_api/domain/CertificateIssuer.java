package com.attia.advanced_auth_api.domain;

import java.time.Instant;

/** ACME seam (H-08): simulated in demos, the HTTPS front (Caddy) when SERVER_IP is set. */
public interface CertificateIssuer {
	record Certificate(String issuer, Instant issuedAt, Instant expiresAt, String serial) {
	}

	/** The certificate could not be obtained now; trying again later is fine. */
	class CertificateException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public CertificateException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/** @throws CertificateException when there is no valid certificate yet */
	Certificate issue(String domain);
}
