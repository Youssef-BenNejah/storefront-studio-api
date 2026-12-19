package com.attia.advanced_auth_api.shopper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * BACKEND-API.md 4.6 {@code shoppers}: the customers of one store, a separate identity space from {@code users}.
 * Unique per {@code (storeId, email)}.
 */
@Document(collection = "shoppers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShopperDocument {
	@Id
	private String id;
	private String storeId;
	private String email;
	private String passwordHash;
	private String name;
	private String phone;
	private boolean marketingOptIn;
	/** The {@code customers} row of the same e-mail: guest orders placed before registering belong to it. */
	private String customerId;
	@Builder.Default
	private List<Address> addresses = new ArrayList<>();
	private boolean emailVerified;
	private int failedAttempts;
	private boolean locked;
	private Instant lockExpiresAt;
	private Instant lastLoginAt;
	/** Set by the GDPR erase (U-12): the personal data is gone, the id stays. */
	private Instant anonymisedAt;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Address {
		private String id;
		private String label;
		private String name;
		private String phone;
		private String address;
		private String city;
		private String postalCode;
		private String country;
		private boolean defaultAddress;
	}
}
