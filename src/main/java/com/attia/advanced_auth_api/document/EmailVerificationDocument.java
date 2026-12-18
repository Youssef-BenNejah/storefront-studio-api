package com.attia.advanced_auth_api.document;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A single-use e-mail verification token; only its SHA-256 hash is stored. */
@Document(collection = "email_verifications")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailVerificationDocument {
	@Id
	private String id;
	private String userId;
	private String tokenHash;
	private Instant expiresAt;
	private Instant usedAt;
	@CreatedDate
	private Instant createdAt;
}
