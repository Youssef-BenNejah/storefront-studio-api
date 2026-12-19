package com.attia.advanced_auth_api.webhook;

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

/** R-31: one URL a store wants its events delivered to. The signing secret is AES-GCM encrypted at rest. */
@Document(collection = "webhook_endpoints")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WebhookEndpointDocument {
	@Id
	private String id;
	private String storeId;
	private String url;
	/** Event names, or {@code *} for all of them. */
	@Builder.Default
	private List<String> events = new ArrayList<>();
	private String secretEnc;
	private String secretHint;
	@Builder.Default
	private boolean active = true;
	private String createdBy;
	private Instant createdAt;
	private Instant lastDeliveryAt;
	private Integer lastStatus;
}
