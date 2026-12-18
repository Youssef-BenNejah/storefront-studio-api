package com.attia.advanced_auth_api.store;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Remembers the outcome of a request carrying an {@code Idempotency-Key} for 24 hours (BACKEND-API.md 3.6). */
@Document(collection = "idempotency_keys")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IdempotencyRecord {
	@Id
	private String id;
	private String userId;
	private String key;
	private String scope;
	private String requestHash;
	private String resourceId;
	private Instant createdAt;
}
