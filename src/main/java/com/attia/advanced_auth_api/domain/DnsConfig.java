package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.config.AppProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DnsConfig {
	/** Demo features on (dev or DEMO_MODE): the simulated verifier; otherwise the real resolver lookup. */
	@Bean
	public DnsVerifier dnsVerifier(AppProperties app) {
		return app.isDemoFeatures() ? new DemoDnsVerifier() : new JndiDnsVerifier();
	}

	@Bean
	public CertificateIssuer certificateIssuer() {
		return new SimulatedCertificateIssuer();
	}
}
