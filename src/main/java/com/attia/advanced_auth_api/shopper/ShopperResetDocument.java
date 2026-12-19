package com.attia.advanced_auth_api.shopper;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** U-07: a single-use, hashed, short-lived reset token. */
@Document(collection = "shopper_resets")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShopperResetDocument {
	@Id
	private String id;
	private String shopperId;
	private String storeId;
	private String tokenHash;
	private Instant expiresAt;
	private Instant usedAt;
}
