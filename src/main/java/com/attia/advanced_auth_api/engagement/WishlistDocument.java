package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code wishlists}: one per shopper, or one per anonymous {@code X-Wishlist-Token}. */
@Document(collection = "wishlists")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WishlistDocument {
	@Id
	private String id;
	private String storeId;
	private String shopperId;
	private String tokenHash;
	@Builder.Default
	private List<String> productIds = new ArrayList<>();
	private Instant createdAt;
	private Instant updatedAt;
	/** Anonymous lists expire (TTL index); a shopper's list does not. */
	private Instant expiresAt;
}
