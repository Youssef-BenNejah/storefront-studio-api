package com.attia.advanced_auth_api.twofactor;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.SessionService;
import com.attia.advanced_auth_api.util.AppSecrets;
import com.attia.advanced_auth_api.util.TokenHasher;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** A-14 … A-18: TOTP enrolment, verification, recovery codes. Secrets are encrypted at rest. */
@Service
public class TwoFactorService {
	static final String SECRET_LABEL = "totp-secret";
	static final String CHALLENGE_LABEL = "2fa-challenge";
	static final long CHALLENGE_TTL_SECONDS = 300;
	private static final String ISSUER = "Storefront Studio";
	private static final String CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
	private static final SecureRandom RANDOM = new SecureRandom();

	private final UserRepository users;
	private final MongoTemplate mongo;
	private final AppSecrets secrets;
	private final PasswordEncoder passwordEncoder;
	private final AuditService audit;
	private final SessionService sessions;

	public TwoFactorService(UserRepository users, MongoTemplate mongo, AppSecrets secrets,
			PasswordEncoder passwordEncoder, AuditService audit, SessionService sessions) {
		this.users = users;
		this.mongo = mongo;
		this.secrets = secrets;
		this.passwordEncoder = passwordEncoder;
		this.audit = audit;
		this.sessions = sessions;
	}

	public record Setup(String secret, String otpauthUri, String qrPngBase64) {
	}

	public record Enabled(List<String> recoveryCodes) {
	}

	public Setup setup(String userId) {
		UserDocument user = user(userId);
		if (user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Two-factor authentication is already on");
		}
		String secret = Totp.newSecret();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(userId)),
				new Update().set("twoFactorPendingSecretEnc", secrets.encrypt(SECRET_LABEL, secret)), UserDocument.class);
		String uri = "otpauth://totp/" + enc(ISSUER) + ":" + enc(user.getEmail()) + "?secret=" + secret + "&issuer="
				+ enc(ISSUER) + "&algorithm=SHA1&digits=6&period=30";
		return new Setup(secret, uri, qr(uri));
	}

	public Enabled enable(String userId, String code, String ip, String agent) {
		UserDocument user = user(userId);
		if (user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Two-factor authentication is already on");
		}
		if (user.getTwoFactorPendingSecretEnc() == null) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Start the setup first");
		}
		String secret = secrets.decrypt(SECRET_LABEL, user.getTwoFactorPendingSecretEnc());
		long step = Totp.matchingStep(secret, code, Totp.stepAt(Instant.now().getEpochSecond()));
		if (step < 0) {
			throw invalidCode();
		}
		List<String> codes = newRecoveryCodes();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(userId)),
				new Update().set("twoFactorEnabled", true).set("twoFactorSecretEnc", user.getTwoFactorPendingSecretEnc())
						.unset("twoFactorPendingSecretEnc").set("twoFactorLastStep", step)
						.set("recoveryCodeHashes", hashes(codes)),
				UserDocument.class);
		audit.log(userId, AuditAction.TWO_FACTOR_ENABLED, ip, agent);
		return new Enabled(codes);
	}

	public void disable(String userId, String password, String code, String recoveryCode, String ip,
			String agent) {
		UserDocument user = user(userId);
		if (!user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Two-factor authentication is off");
		}
		if (password == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "password: is wrong",
					List.of(new FieldIssue("password", "is wrong")));
		}
		verifySecondFactor(user, code, recoveryCode);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(userId)),
				new Update().set("twoFactorEnabled", false).unset("twoFactorSecretEnc")
						.unset("twoFactorPendingSecretEnc").set("recoveryCodeHashes", new ArrayList<String>()),
				UserDocument.class);
		audit.log(userId, AuditAction.TWO_FACTOR_DISABLED, ip, agent);
	}

	/** A-18: new codes replace the old ones; the current authenticator code proves it is the owner. */
	public Enabled regenerateRecoveryCodes(String userId, String code, String recoveryCode) {
		UserDocument user = user(userId);
		if (!user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Two-factor authentication is off");
		}
		verifySecondFactor(user, code, recoveryCode);
		List<String> codes = newRecoveryCodes();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(userId)),
				new Update().set("recoveryCodeHashes", hashes(codes)), UserDocument.class);
		return new Enabled(codes);
	}

	// ------------------------------------------------------------------ login (A-02 / A-17)

	public String newChallenge(String userId) {
		return secrets.sign(CHALLENGE_LABEL, userId + ":" + (Instant.now().getEpochSecond() + CHALLENGE_TTL_SECONDS));
	}

	/** The user a valid, unexpired challenge token was issued for. */
	public UserDocument userOfChallenge(String challengeToken) {
		String payload = secrets.verify(CHALLENGE_LABEL, challengeToken);
		if (payload == null || !payload.contains(":")) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.TWO_FACTOR_INVALID,
					"The sign-in expired, start again");
		}
		String[] parts = payload.split(":");
		if (Long.parseLong(parts[1]) < Instant.now().getEpochSecond()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.TWO_FACTOR_INVALID,
					"The sign-in expired, start again");
		}
		return user(parts[0]);
	}

	/** Accepts a TOTP code or a recovery code (both single use). Throws {@code TWO_FACTOR_INVALID} otherwise. */
	public void verifySecondFactor(UserDocument user, String code, String recoveryCode) {
		if (recoveryCode != null && !recoveryCode.isBlank()) {
			if (!consumeRecoveryCode(user.getId(), recoveryCode)) {
				throw invalidCode();
			}
			return;
		}
		String secret = secrets.decrypt(SECRET_LABEL, user.getTwoFactorSecretEnc());
		long step = Totp.matchingStep(secret, code == null ? null : code.trim(),
				Totp.stepAt(Instant.now().getEpochSecond()));
		if (step < 0 || step <= user.getTwoFactorLastStep()) {
			throw invalidCode();
		}
		// compare-and-set: two parallel requests with the same code cannot both pass
		long modified = mongo.updateFirst(Query.query(Criteria.where("_id").is(user.getId())
				.and("twoFactorLastStep").lt(step)), new Update().set("twoFactorLastStep", step),
				UserDocument.class).getModifiedCount();
		if (modified != 1) {
			throw invalidCode();
		}
	}

	private boolean consumeRecoveryCode(String userId, String submitted) {
		String hash = TokenHasher.sha256(submitted.trim().toLowerCase());
		return mongo.updateFirst(Query.query(Criteria.where("_id").is(userId).and("recoveryCodeHashes").is(hash)),
				new Update().pull("recoveryCodeHashes", hash), UserDocument.class).getModifiedCount() == 1;
	}

	private static ApiException invalidCode() {
		return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.TWO_FACTOR_INVALID, "That code is not valid");
	}

	private List<String> newRecoveryCodes() {
		List<String> out = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			StringBuilder sb = new StringBuilder();
			for (int j = 0; j < 10; j++) {
				if (j == 5) {
					sb.append('-');
				}
				sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
			}
			out.add(sb.toString());
		}
		return out;
	}

	private static List<String> hashes(List<String> codes) {
		return new ArrayList<>(codes.stream().map(c -> TokenHasher.sha256(c.toLowerCase())).toList());
	}

	private UserDocument user(String id) {
		return users.findById(id).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
				ErrorCode.UNAUTHENTICATED, "Authentication required"));
	}

	private static String enc(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static String qr(String text) {
		try {
			BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 240, 240);
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			MatrixToImageWriter.writeToStream(matrix, "PNG", out);
			return Base64.getEncoder().encodeToString(out.toByteArray());
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}
}
