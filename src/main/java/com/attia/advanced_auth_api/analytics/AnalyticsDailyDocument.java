package com.attia.advanced_auth_api.analytics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** {@code analytics_daily}: the rollup of one store's events for one UTC day. Unique on {@code (storeId, date)}. */
@Document(collection = "analytics_daily")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnalyticsDailyDocument {
	@Id
	private String id;
	private String storeId;
	/** {@code yyyy-MM-dd}, UTC. */
	private String date;
	/** Distinct {@code sessionId}s that sent at least one event that day. */
	private long visitors;
	/** Visits: a visitor's events more than 30 minutes apart start a new session. */
	private long sessions;
	private long pageViews;
	/** Distinct visitors that reached each funnel step that day. */
	private long productViewers;
	private long cartAdders;
	private long checkoutStarters;
	private long purchasers;
	@Builder.Default
	private List<PageCount> topPages = new ArrayList<>();
	@Builder.Default
	private List<ReferrerCount> topReferrers = new ArrayList<>();
	@Builder.Default
	private Map<String, Long> devices = new LinkedHashMap<>();
	/**
	 * Short one-way keys of the visitors (first 12 hex of SHA-256 of the session id; never the id itself), so a range
	 * can count a person once instead of once per day. Capped; the day's counters stay exact beyond the cap.
	 */
	@Builder.Default
	private List<String> visitorKeys = new ArrayList<>();
	/** Same keys per funnel step: {@code product_view, add_to_cart, begin_checkout, purchase}. */
	@Builder.Default
	private Map<String, List<String>> stepKeys = new LinkedHashMap<>();
	private java.time.Instant computedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class PageCount {
		private String path;
		private long views;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ReferrerCount {
		private String referrer;
		private long visits;
	}
}
