package com.attia.advanced_auth_api.webhook;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One event for one endpoint, with the state of its delivery attempts. */
@Document(collection = "webhook_deliveries")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WebhookDeliveryDocument {
	public static final String PENDING = "pending";
	public static final String SUCCEEDED = "succeeded";
	public static final String FAILED = "failed";

	@Id
	private String id;
	private String storeId;
	private String endpointId;
	/** Stable across retries: the receiver's idempotency key ({@code X-Webhook-Id}). */
	private String eventId;
	private String event;
	/** The exact JSON that is signed and sent. */
	private String payload;
	private String state;
	private int attempts;
	private Instant nextAttemptAt;
	/** While a worker holds the delivery; an expired lease means the worker died. */
	private Instant lockedUntil;
	private Integer lastStatus;
	private String lastError;
	private Instant createdAt;
	private Instant deliveredAt;
}
