package com.attia.advanced_auth_api.domain;

import java.time.Instant;

/** ACME seam (H-08). Only the simulated issuer exists; a real one would order a Let's Encrypt certificate. */
public interface CertificateIssuer {
	record Certificate(String issuer, Instant issuedAt, Instant expiresAt, String serial) {
	}

	Certificate issue(String domain);
}
