package com.attia.advanced_auth_api.admin;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Re-applies the feature flags an administrator saved (V-12) when the application starts. */
@Component
public class FlagBootstrap implements ApplicationRunner {
	private final AdminService admin;

	public FlagBootstrap(AdminService admin) {
		this.admin = admin;
	}

	@Override
	public void run(ApplicationArguments args) {
		admin.applyPersistedFlags();
	}
}
