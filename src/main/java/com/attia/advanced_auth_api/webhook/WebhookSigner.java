package com.attia.advanced_auth_api.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * {@code X-Signature: sha256=<hex>} = HMAC-SHA256 over {@code <X-Webhook-Timestamp> + "." + <raw body>}. The timestamp
 * is part of the signed text so a captured request cannot be replayed later (receivers reject old timestamps).
 */
public final class WebhookSigner {
	private WebhookSigner() {
	}

	public static String sign(String secret, long timestamp, String body) {
		return "sha256=" + hmac(secret, timestamp + "." + body);
	}

	/** Inbound (W-10 … W-12): providers sign the raw body only. */
	public static String signBody(String secret, byte[] body) {
		return "sha256=" + hmac(secret, body);
	}

	public static boolean matches(String expected, String actual) {
		return actual != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
				actual.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
	}

	private static String hmac(String secret, String text) {
		return hmac(secret, text.getBytes(StandardCharsets.UTF_8));
	}

	private static String hmac(String secret, byte[] data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(data));
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
