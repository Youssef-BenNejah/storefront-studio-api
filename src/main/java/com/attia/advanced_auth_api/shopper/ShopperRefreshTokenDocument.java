package com.attia.advanced_auth_api.shopper;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Mirrors {@code refresh_tokens} for shoppers: only the SHA-256 of the token is stored, rotated on every use. */
@Document(collection = "shopper_refresh_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShopperRefreshTokenDocument {
	@Id
	private String id;
	private String shopperId;
	private String storeId;
	private String tokenHash;
	/** One family per sign-in; reuse of a rotated token revokes the whole family. */
	private String family;
	private boolean revoked;
	private Instant rotatedAt;
	private Instant expiresAt;
	private String ip;
	private String userAgent;
	private Instant createdAt;
}
