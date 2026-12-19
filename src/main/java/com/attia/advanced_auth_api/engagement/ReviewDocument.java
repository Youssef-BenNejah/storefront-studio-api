package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code reviews}. Only {@code approved} reviews are public. */
@Document(collection = "reviews")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReviewDocument {
	public static final String PENDING = "pending";
	public static final String APPROVED = "approved";
	public static final String REJECTED = "rejected";

	@Id
	private String id;
	private String storeId;
	private String productId;
	private String productTitle;
	private String productSlug;
	private String shopperId;
	private String name;
	private int rating;
	private String title;
	private String body;
	private String status;
	private boolean verifiedPurchase;
	private String moderatedBy;
	private Instant moderatedAt;
	private Instant createdAt;
}
