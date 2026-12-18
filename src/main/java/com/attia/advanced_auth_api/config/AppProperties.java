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
	private boolean demoMode;
	private int passwordResetTtlMinutes = 30;
	private int emailVerificationTtlHours = 24;

	public boolean isDev() {
		return env != null && env.equalsIgnoreCase("dev");
	}
}
