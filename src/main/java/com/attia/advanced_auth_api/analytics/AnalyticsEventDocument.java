package com.attia.advanced_auth_api.analytics;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * BACKEND-API.md 4.7 {@code analytics_events}: one beacon event (T-60). No IP, no user agent and no account id are
 * kept: {@code sessionId} is a random id the browser made up. TTL 400 days on {@code at}.
 */
@Document(collection = "analytics_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnalyticsEventDocument {
	@Id
	private String id;
	private String storeId;
	private String type;
	private String sessionId;
	private String path;
	private String productId;
	private Double value;
	/** Host of the page that sent the visitor here, for the first page of a session only. */
	private String referrer;
	/** {@code mobile}, {@code tablet} or {@code desktop}, derived from the user agent and then forgotten. */
	private String device;
	private Instant at;
}
