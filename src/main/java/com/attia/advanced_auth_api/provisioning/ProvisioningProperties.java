package com.attia.advanced_auth_api.provisioning;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code provisioning.*}: pacing of the simulated pipeline and the DNS wait. */
@ConfigurationProperties(prefix = "provisioning")
@Getter
@Setter
public class ProvisioningProperties {
	/** Pause after each sub-step so the live log is readable; 0 disables it (tests). */
	private long stepDelayMs = 350;
	/** How long the "simulate a DNS delay" demo option waits before it continues on its own. */
	private long simulatedDelayMs = 90_000;
	/** Checks of the DNS step before the job starts waiting. */
	private int dnsAttempts = 4;
	/** Milliseconds between checks while waiting for real DNS. */
	private long dnsPollMs = 30_000;
	/** Give up waiting for DNS after this many minutes (the job fails and can be retried). */
	private long dnsTimeoutMinutes = 120;
	/** A running job whose lease is older than this is considered orphaned and re-queued. */
	private long leaseSeconds = 90;
	/** Seconds a signed export download link stays valid. */
	private long exportTtlSeconds = 3600;
}
