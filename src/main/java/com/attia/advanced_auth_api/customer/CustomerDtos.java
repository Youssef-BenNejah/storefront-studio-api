package com.attia.advanced_auth_api.customer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.Data;

public final class CustomerDtos {
	private CustomerDtos() {
	}

	/** O-05 (all fields) and O-04 (only the ones that are present change). */
	@Data
	public static class CustomerRequest {
		private String name;
		private String email;
		private String phone;
		private String address;
		private List<String> tags;
		private String notes;
		private Boolean marketingOptIn;
	}

	public record CustomerView(String id, String name, String email, String phone, String address, String notes,
			List<String> tags, boolean marketingOptIn, int ordersCount, BigDecimal totalSpent, BigDecimal aov,
			Instant lastOrderAt, Instant createdAt) {
	}

	/** One order of a customer or of a discount code, read from the {@code orders} collection (phase 3 writes it). */
	public record OrderRef(String id, String number, String status, BigDecimal total, String customerName,
			Instant placedAt) {
	}

	@Data
	public static class EmailRequest {
		private String subject;
		private String body;
	}
}
