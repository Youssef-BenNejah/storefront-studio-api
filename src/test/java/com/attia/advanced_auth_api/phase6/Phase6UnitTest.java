package com.attia.advanced_auth_api.phase6;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.analytics.EventService;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.webhook.WebhookProperties;
import com.attia.advanced_auth_api.webhook.WebhookSigner;
import com.attia.advanced_auth_api.webhook.WebhookUrlGuard;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Phase 6 rules that need no database: signatures, SSRF guard, beacon helpers. */
class Phase6UnitTest {
	@Test
	void signatureCoversTimestampAndBodyAndComparesInConstantTime() {
		String sig = WebhookSigner.sign("whsec_secret", 1700000000L, "{\"a\":1}");
		assertThat(sig).startsWith("sha256=").hasSize("sha256=".length() + 64);
		assertThat(WebhookSigner.sign("whsec_secret", 1700000000L, "{\"a\":1}")).isEqualTo(sig);
		assertThat(WebhookSigner.sign("whsec_secret", 1700000001L, "{\"a\":1}")).isNotEqualTo(sig);
		assertThat(WebhookSigner.sign("whsec_secret", 1700000000L, "{\"a\":2}")).isNotEqualTo(sig);
		assertThat(WebhookSigner.sign("whsec_other", 1700000000L, "{\"a\":1}")).isNotEqualTo(sig);
		assertThat(WebhookSigner.matches(sig, sig)).isTrue();
		assertThat(WebhookSigner.matches(sig, null)).isFalse();
		assertThat(WebhookSigner.matches(sig, "sha256=" + "0".repeat(64))).isFalse();
	}

	@Test
	void webhookTargetsMustBePublicHttps() {
		WebhookUrlGuard guard = new WebhookUrlGuard(new WebhookProperties());
		for (String bad : new String[] {"http://example.com/x", "https://user:pw@example.com/x",
				"https://127.0.0.1/x", "https://localhost/x", "https://10.0.0.5/x", "https://192.168.1.2/x",
				"https://169.254.169.254/latest/meta-data", "https://[::1]/x", "ftp://example.com", "not a url", ""}) {
			assertThatThrownBy(() -> guard.check(bad)).as(bad).isInstanceOf(ApiException.class);
		}
		WebhookProperties lax = new WebhookProperties();
		lax.setAllowPrivateTargets(true);
		assertThat(new WebhookUrlGuard(lax).check("http://127.0.0.1:9000/hook").getPort()).isEqualTo(9000);
	}

	@Test
	void beaconClampsClocksAndKeepsOnlyReferrerHosts() {
		Instant now = Instant.parse("2026-06-01T12:00:00Z");
		assertThat(EventService.at(null, now)).isEqualTo(now);
		assertThat(EventService.at("2026-06-01T11:59:00Z", now)).isEqualTo(Instant.parse("2026-06-01T11:59:00Z"));
		assertThat(EventService.at("2020-01-01T00:00:00Z", now)).isEqualTo(now);
		assertThat(EventService.at("2030-01-01T00:00:00Z", now)).isEqualTo(now);
		assertThat(EventService.host("https://www.Google.com/search?q=secret#x")).isEqualTo("www.google.com");
		assertThat(EventService.host("garbage")).isNull();
		// page paths lose their query and fragment (an order link carries a signed token)
		assertThat(EventService.cleanPath("/order/1097?token=abc.def")).isEqualTo("/order/1097");
		assertThat(EventService.cleanPath("/search#top")).isEqualTo("/search");
		assertThat(EventService.cleanPath("/collections/shoes")).isEqualTo("/collections/shoes");
		assertThat(EventService.cleanPath(null)).isNull();
		assertThat(EventService.device("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0) Mobile")).isEqualTo("mobile");
		assertThat(EventService.device("Mozilla/5.0 (iPad; CPU OS 17_0)")).isEqualTo("tablet");
		assertThat(EventService.device("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")).isEqualTo("desktop");
	}

	private static com.attia.advanced_auth_api.analytics.AnalyticsDailyDocument day(long visitors, String... ids) {
		java.util.List<String> keys = new java.util.ArrayList<>();
		for (String id : ids) {
			keys.add(com.attia.advanced_auth_api.analytics.EventRollup.key(id));
		}
		return com.attia.advanced_auth_api.analytics.AnalyticsDailyDocument.builder().visitors(visitors)
				.visitorKeys(keys).build();
	}

	@Test
	void aVisitorWhoComesOnSeveralDaysCountsOnceInARange() {
		var a = day(2, "visitorA-0001", "visitorB-0002");
		var b = day(2, "visitorA-0001", "visitorC-0003");
		var c = day(1, "visitorA-0001");
		assertThat(com.attia.advanced_auth_api.analytics.AnalyticsService.uniqueVisitors(java.util.List.of(a, b, c)))
				.isEqualTo(3);
		// a day whose key list was capped keeps its exact count as a surplus; an old rollup without keys is taken as it is
		var capped = day(10, "visitorA-0001");
		var old = com.attia.advanced_auth_api.analytics.AnalyticsDailyDocument.builder().visitors(4).build();
		assertThat(com.attia.advanced_auth_api.analytics.AnalyticsService.uniqueVisitors(java.util.List.of(a, capped,
				old))).isEqualTo(2 + 9 + 4);
		assertThat(com.attia.advanced_auth_api.analytics.AnalyticsService.uniqueVisitors(java.util.List.of())).isZero();
	}
}
