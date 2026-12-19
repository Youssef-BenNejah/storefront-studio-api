package com.attia.advanced_auth_api.phase4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.analytics.AnalyticsService;
import com.attia.advanced_auth_api.analytics.AnalyticsService.Period;
import com.attia.advanced_auth_api.exception.ApiException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AnalyticsMathTest {
	private final AnalyticsService service = new AnalyticsService(null, null);

	@Test
	void periodsAreWholeUtcDaysWithAPreviousWindowOfTheSameLength() {
		Period p = service.period("30d", null, null);
		assertThat(p.days()).isEqualTo(30);
		assertThat(Duration.between(p.start(), p.end()).toDays()).isEqualTo(30);
		assertThat(p.previousStart()).isEqualTo(p.start().minus(Duration.ofDays(30)));
		assertThat(p.end().toString()).endsWith("T00:00:00Z");
		assertThat(service.period(null, null, null).days()).isEqualTo(30);
		assertThat(service.period("7d", null, null).days()).isEqualTo(7);
		assertThat(service.period("90d", null, null).days()).isEqualTo(90);
	}

	@Test
	void customRangeIsInclusiveAndBounded() {
		Period p = service.period(null, "2026-03-01", "2026-03-10");
		assertThat(p.days()).isEqualTo(10);
		assertThat(p.start().toString()).isEqualTo("2026-03-01T00:00:00Z");
		assertThat(p.end().toString()).isEqualTo("2026-03-11T00:00:00Z");
		assertThatThrownBy(() -> service.period(null, "2026-03-10", "2026-03-01")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> service.period(null, "2020-01-01", "2026-01-01")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> service.period("1y", null, null)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> service.period(null, "nope", "2026-01-01")).isInstanceOf(ApiException.class);
	}
}
