package com.attia.advanced_auth_api.domain;

import java.io.IOException;

/** The real issuer: the HTTPS front orders and renews the certificates, this makes it do so and reads the result. */
public class EdgeCertificateIssuer implements CertificateIssuer {
	/** Let's Encrypt usually needs a few seconds. */
	private static final int TIMEOUT_MS = 60_000;

	private final EdgeProbe probe;

	public EdgeCertificateIssuer(EdgeProbe probe) {
		this.probe = probe;
	}

	@Override
	public Certificate issue(String domain) {
		try {
			EdgeProbe.Seen seen = probe.look(domain, TIMEOUT_MS);
			// www has its own certificate; asking now spares the first visitor the wait
			probe.look("www." + domain, TIMEOUT_MS);
			return new Certificate(seen.issuer(), seen.issuedAt(), seen.expiresAt(), seen.serial());
		} catch (IOException ex) {
			throw new CertificateException("No valid HTTPS certificate for " + domain + " yet", ex);
		}
	}
}
