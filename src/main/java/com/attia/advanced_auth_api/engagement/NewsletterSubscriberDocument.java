package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code newsletter_subscribers}; unique per {@code (storeId, email)}. */
@Document(collection = "newsletter_subscribers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NewsletterSubscriberDocument {
	public static final String PENDING = "pending";
	public static final String CONFIRMED = "confirmed";
	public static final String UNSUBSCRIBED = "unsubscribed";
	public static final String BOUNCED = "bounced";

	@Id
	private String id;
	private String storeId;
	private String email;
	private String status;
	private String source;
	private Instant confirmedAt;
	private Instant unsubscribedAt;
	private Instant createdAt;
	private Instant updatedAt;
}
