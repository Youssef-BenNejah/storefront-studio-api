package com.attia.advanced_auth_api.webhook;

import java.util.HashMap;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code webhooks.*}: delivery pacing, retry back-off and the secrets that sign inbound provider calls. */
@ConfigurationProperties(prefix = "webhooks")
@Getter
@Setter
public class WebhookProperties {
	/** Milliseconds between sweeps for deliveries that are due. */
	private long pollMs = 2000;
	/** Total tries per delivery (the first one plus the retries). */
	private int maxAttempts = 6;
	/** Seconds before the first retry; every further retry waits four times longer (capped at six hours). */
	private long backoffBaseSeconds = 30;
	private int timeoutSeconds = 8;
	/** Tests only: lets deliveries reach 127.0.0.1. Never set it in production (SSRF guard). */
	private boolean allowPrivateTargets;
	/** Deliveries older than this are deleted. */
	private int retentionDays = 14;
	/** Max endpoints per store. */
	private int maxEndpoints = 10;
	/** W-10 … W-12: provider id to shared secret ({@code WEBHOOKS_INBOUND_SECRETS_STRIPE=…}). No secret, no endpoint. */
	private Map<String, String> inboundSecrets = new HashMap<>();
}
