package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.config.AppProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Real DNS and certificates once SERVER_IP is set; until then dev and DEMO_MODE use the simulation. */
@Configuration
public class DnsConfig {
	@Bean
	public DnsVerifier dnsVerifier(AppProperties app, DomainProperties domains) {
		return !domains.isReal() && app.isDemoFeatures() ? new DemoDnsVerifier()
				: new JndiDnsVerifier(domains.getServerIp());
	}

	@Bean
	public CertificateIssuer certificateIssuer(DomainProperties domains, EdgeProbe probe) {
		return domains.isReal() ? new EdgeCertificateIssuer(probe) : new SimulatedCertificateIssuer();
	}
}
