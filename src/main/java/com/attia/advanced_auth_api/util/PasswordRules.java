package com.attia.advanced_auth_api.util;

/** The single password policy, shared by every request that accepts a new password. */
public final class PasswordRules {
	public static final String PATTERN = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[\\W_]).{8,}$";
	public static final String MESSAGE =
			"Password must be at least 8 characters and include uppercase, lowercase, digit, and special character";

	private PasswordRules() {
	}
}
