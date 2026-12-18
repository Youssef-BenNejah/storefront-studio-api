package com.attia.advanced_auth_api.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code discounts} ({@code usageLimit} 0 = unlimited). */
@Document(collection = "discounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DiscountDocument {
	@Id
	private String id;
	private String storeId;
	private String code;
	private String type;
	private BigDecimal value;
	private BigDecimal minimum;
	private Instant expiresAt;
	private int usageLimit;
	private int used;
	@Builder.Default
	private boolean active = true;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
}
