package com.attia.advanced_auth_api.customer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code customers}. The three aggregates are written by the order flow (phase 3). */
@Document(collection = "customers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomerDocument {
	@Id
	private String id;
	private String storeId;
	private String name;
	private String email;
	private String phone;
	private String address;
	private String shopperId;
	private boolean marketingOptIn;
	private String notes;
	@Builder.Default
	private List<String> tags = new ArrayList<>();
	private int ordersCount;
	@Builder.Default
	private BigDecimal totalSpent = BigDecimal.ZERO;
	private Instant lastOrderAt;
	/** Set by the GDPR erase (O-06): the personal data is gone, the order totals stay. */
	private Instant anonymisedAt;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
}
