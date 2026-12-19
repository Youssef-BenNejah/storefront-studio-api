package com.attia.advanced_auth_api.domain;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/** Pretends to be Let's Encrypt: a 90-day certificate with a random serial. Nothing is ordered anywhere. */
public class SimulatedCertificateIssuer implements CertificateIssuer {
	private static final SecureRandom RANDOM = new SecureRandom();

	@Override
	public Certificate issue(String domain) {
		byte[] serial = new byte[8];
		RANDOM.nextBytes(serial);
		Instant now = Instant.now();
		return new Certificate("Let's Encrypt R11 (simulated)", now, now.plus(Duration.ofDays(90)),
				HexFormat.of().formatHex(serial));
	}
}
