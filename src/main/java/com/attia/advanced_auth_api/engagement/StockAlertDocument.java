package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code stock_alerts}: "notify me when back in stock"; unique per store, product and e-mail. */
@Document(collection = "stock_alerts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StockAlertDocument {
	@Id
	private String id;
	private String storeId;
	private String productId;
	private String email;
	private Instant createdAt;
	private Instant notifiedAt;
}
