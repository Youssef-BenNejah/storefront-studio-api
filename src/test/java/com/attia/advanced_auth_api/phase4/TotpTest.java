package com.attia.advanced_auth_api.phase4;

import static org.assertj.core.api.Assertions.assertThat;

import com.attia.advanced_auth_api.twofactor.Totp;
import org.junit.jupiter.api.Test;

/** RFC 6238 appendix B vectors (SHA-1, secret "12345678901234567890"), last six digits. */
class TotpTest {
	private static final String SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

	@Test
	void matchesTheRfcVectors() {
		assertThat(Totp.code(SECRET, 59 / 30)).isEqualTo("287082");
		assertThat(Totp.code(SECRET, 1111111109L / 30)).isEqualTo("081804");
		assertThat(Totp.code(SECRET, 1111111111L / 30)).isEqualTo("050471");
		assertThat(Totp.code(SECRET, 1234567890L / 30)).isEqualTo("005924");
		assertThat(Totp.code(SECRET, 2000000000L / 30)).isEqualTo("279037");
	}

	@Test
	void acceptsOneStepOfDriftAndNothingElse() {
		long now = 1234567890L / 30;
		assertThat(Totp.matchingStep(SECRET, "005924", now)).isEqualTo(now);
		assertThat(Totp.matchingStep(SECRET, Totp.code(SECRET, now - 1), now)).isEqualTo(now - 1);
		assertThat(Totp.matchingStep(SECRET, Totp.code(SECRET, now + 1), now)).isEqualTo(now + 1);
		assertThat(Totp.matchingStep(SECRET, Totp.code(SECRET, now + 2), now)).isEqualTo(-1);
		assertThat(Totp.matchingStep(SECRET, "12345", now)).isEqualTo(-1);
		assertThat(Totp.matchingStep(SECRET, null, now)).isEqualTo(-1);
	}

	@Test
	void secretsAreBase32AndDifferent() {
		String a = Totp.newSecret();
		assertThat(a).matches("[A-Z2-7]{32}").isNotEqualTo(Totp.newSecret());
	}
}
