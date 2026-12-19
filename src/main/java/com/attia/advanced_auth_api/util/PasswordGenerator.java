package com.attia.advanced_auth_api.util;

import java.security.SecureRandom;

/** A random password that satisfies {@link PasswordRules}: at least one upper, lower, digit and symbol. */
public final class PasswordGenerator {
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
	private static final String DIGIT = "23456789";
	private static final String SYMBOL = "!@#$%&*?-_";
	private static final String ALL = UPPER + LOWER + DIGIT + SYMBOL;

	private PasswordGenerator() {
	}

	public static String generate(int length) {
		int size = Math.max(12, length);
		char[] out = new char[size];
		out[0] = pick(UPPER);
		out[1] = pick(LOWER);
		out[2] = pick(DIGIT);
		out[3] = pick(SYMBOL);
		for (int i = 4; i < size; i++) {
			out[i] = pick(ALL);
		}
		for (int i = size - 1; i > 0; i--) {
			int j = RANDOM.nextInt(i + 1);
			char tmp = out[i];
			out[i] = out[j];
			out[j] = tmp;
		}
		return new String(out);
	}

	private static char pick(String alphabet) {
		return alphabet.charAt(RANDOM.nextInt(alphabet.length()));
	}
}
