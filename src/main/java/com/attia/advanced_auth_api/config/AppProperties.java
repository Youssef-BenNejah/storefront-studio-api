package com.attia.advanced_auth_api.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
@Getter
@Setter
public class AppProperties {
	private String env;
	private int port;
	/** Where reset / verification links point (the frontend, not the API). */
	private String frontendBaseUrl = "http://localhost:8081";
	/** DEMO_MODE: seeds admin@demo.store and its 8 demo stores at start-up (never in production). */
	private volatile boolean demoMode;
	/**
	 * ADMIN_EMAILS: accounts with these addresses become platform administrators (role ADMIN, V-01 ... V-12) as soon
	 * as the address is verified, and at start-up. There is no other way to get the role.
	 */
	private java.util.List<String> adminEmails = new java.util.ArrayList<>();
	private int passwordResetTtlMinutes = 30;
	private int emailVerificationTtlHours = 24;

	/** Demo-only behaviour (skip-wait, simulated DNS delay, simulated payment) is allowed in dev or DEMO_MODE. */
	public boolean isDemoFeatures() {
		return demoMode || isDev();
	}

	public boolean isAdminEmail(String email) {
		return email != null && adminEmails.stream().anyMatch(a -> a.trim().equalsIgnoreCase(email.trim()));
	}

	/** Production hardening (Swagger off, nothing demo) keys off this. */
	public boolean isProd() {
		return env != null && (env.equalsIgnoreCase("prod") || env.equalsIgnoreCase("production"));
	}

	public boolean isDev() {
		return env != null && env.equalsIgnoreCase("dev");
	}
}
