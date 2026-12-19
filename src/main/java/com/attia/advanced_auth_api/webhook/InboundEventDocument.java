package com.attia.advanced_auth_api.webhook;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** W-10 … W-12: remembers {@code (provider, eventId)} so a provider that retries is applied once. */
@Document(collection = "webhook_inbox")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InboundEventDocument {
	@Id
	private String id;
	private String provider;
	private String kind;
	private String eventId;
	private Instant receivedAt;
}
