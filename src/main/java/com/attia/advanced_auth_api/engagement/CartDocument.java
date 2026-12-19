package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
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

/** BACKEND-API.md 4.5 {@code carts}: a server-side cart (T-21 … T-28). {@code expiresAt} drives the TTL index. */
@Document(collection = "carts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CartDocument {
	@Id
	private String id;
	private String storeId;
	/** Set for a signed-in shopper's cart. */
	private String shopperId;
	/** SHA-256 of the {@code X-Cart-Token} of an anonymous cart. */
	private String tokenHash;
	@Builder.Default
	private List<Line> lines = new ArrayList<>();
	private String couponCode;
	private Instant createdAt;
	private Instant updatedAt;
	private Instant expiresAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Line {
		private String id;
		private String productId;
		private int quantity;
		private Map<String, String> selections = new LinkedHashMap<>();
	}
}
