package com.attia.advanced_auth_api.discount;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Data;

public final class DiscountDtos {
	private DiscountDtos() {
	}

	@Data
	public static class DiscountRequest {
		private String code;
		private String type;
		private BigDecimal value;
		private BigDecimal minimum;
		private Instant expiresAt;
		private Integer usageLimit;
		private Boolean active;
	}

	@Data
	public static class ActiveRequest {
		private Boolean active;
	}

	/** {@code usageLimit} 0 means unlimited; {@code expired} is derived from {@code expiresAt}. */
	public record DiscountView(String id, String code, String type, BigDecimal value, BigDecimal minimum,
			Instant expiresAt, int usageLimit, int used, boolean active, boolean expired, Instant createdAt,
			Instant updatedAt) {
	}
}
