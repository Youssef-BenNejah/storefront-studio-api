package com.attia.advanced_auth_api.util;

import com.attia.advanced_auth_api.config.JwtProperties;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Server-side secret material derived from one env key ({@code APP_SECRET_KEY}, falling back to the JWT private
 * key): AES-GCM for secrets at rest (TOTP) and HMAC for short-lived signed tokens (2FA challenge, design preview).
 * Different labels give independent keys.
 */
@Component
public class AppSecrets {
	private static final SecureRandom RANDOM = new SecureRandom();
	private final String master;

	public AppSecrets(@Value("${app.secret-key:}") String secretKey, JwtProperties jwt) {
		String chosen = secretKey != null && !secretKey.isBlank() ? secretKey : jwt.getPrivateKey();
		this.master = chosen == null ? "" : chosen;
	}

	private byte[] key(String label) {
		if (master.isBlank()) {
			throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
					"No server secret is configured (APP_SECRET_KEY)");
		}
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(master.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public String encrypt(String label, String plain) {
		try {
			byte[] iv = new byte[12];
			RANDOM.nextBytes(iv);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(label), "AES"), new GCMParameterSpec(128, iv));
			byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			byte[] out = new byte[iv.length + body.length];
			System.arraycopy(iv, 0, out, 0, iv.length);
			System.arraycopy(body, 0, out, iv.length, body.length);
			return Base64.getEncoder().encodeToString(out);
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public String decrypt(String label, String cipherText) {
		try {
			byte[] in = Base64.getDecoder().decode(cipherText);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(label), "AES"),
					new GCMParameterSpec(128, in, 0, 12));
			return new String(cipher.doFinal(in, 12, in.length - 12), StandardCharsets.UTF_8);
		} catch (GeneralSecurityException | IllegalArgumentException ex) {
			throw new IllegalStateException("Stored secret cannot be decrypted", ex);
		}
	}

	/** {@code base64url(payload).base64url(hmac)}. */
	public String sign(String label, String payload) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
				+ "." + mac(label, payload);
	}

	/** The payload of a token made by {@link #sign}, or {@code null} when the signature does not match. */
	public String verify(String label, String token) {
		if (token == null) {
			return null;
		}
		int dot = token.indexOf('.');
		if (dot < 1) {
			return null;
		}
		try {
			String payload = new String(Base64.getUrlDecoder().decode(token.substring(0, dot)),
					StandardCharsets.UTF_8);
			boolean ok = MessageDigest.isEqual(mac(label, payload).getBytes(StandardCharsets.UTF_8),
					token.substring(dot + 1).getBytes(StandardCharsets.UTF_8));
			return ok ? payload : null;
		} catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private String mac(String label, String payload) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key(label), "HmacSHA256"));
			return Base64.getUrlEncoder().withoutPadding()
					.encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
