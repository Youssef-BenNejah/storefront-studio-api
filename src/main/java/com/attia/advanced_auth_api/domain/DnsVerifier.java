package com.attia.advanced_auth_api.domain;

/**
 * Looks up the DNS records a store owner must add (BACKEND-API.md H-07). The real implementation talks to the
 * resolver; the demo implementation flips to {@code VERIFIED} so the flow can be shown without owning a domain.
 */
public interface DnsVerifier {
	enum Status {
		/** Nothing resolves yet. */
		PENDING,
		/** Some records resolve (propagation in progress). */
		PROPAGATING,
		/** Every required record is in place. */
		VERIFIED
	}

	record Result(Status status, String detail) {
	}

	Result check(String domain, String dnsToken);
}
