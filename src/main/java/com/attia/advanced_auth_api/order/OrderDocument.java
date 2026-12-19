package com.attia.advanced_auth_api.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code orders}. Lines snapshot title and price at checkout; totals are server-computed. */
@Document(collection = "orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrderDocument {
	public static final String PENDING = "pending";
	public static final String CONFIRMED = "confirmed";
	public static final String SHIPPED = "shipped";
	public static final String DELIVERED = "delivered";
	public static final String CANCELLED = "cancelled";

	@Id
	private String id;
	private String storeId;
	/** Display number such as {@code #1049}. */
	private String number;
	/** The numeric part of {@link #number}; sortable. */
	private long seq;
	private String customerId;
	private String customerName;
	private String email;
	private String phone;
	@Builder.Default
	private List<Line> lines = new ArrayList<>();
	private String status;
	private String paymentMethod;
	private String paymentStatus;
	private ShippingAddress shippingAddress;
	/** {@code standard} or {@code pickup}. */
	private String delivery;
	private BigDecimal subtotal;
	private BigDecimal discount;
	private BigDecimal shipping;
	private BigDecimal tax;
	private BigDecimal total;
	private BigDecimal refundedAmount;
	private String coupon;
	private String currency;
	@Builder.Default
	private List<TimelineEntry> timeline = new ArrayList<>();
	private String internalNote;
	private String customerNote;
	private String trackingNumber;
	private String carrier;
	private String idempotencyKey;
	/** {@code storefront} or {@code admin}. */
	private String source;
	/** True once the line quantities went back to stock (cancel or refund with restock). */
	private boolean restocked;
	/** Set when an admin first opens the order; drives the "unread" badge (L-12). */
	private Instant seenAt;
	private Instant placedAt;
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Line {
		private String productId;
		private String title;
		private BigDecimal price;
		private int quantity;
		private Map<String, String> selections = new LinkedHashMap<>();
		private String sku;
		private String image;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ShippingAddress {
		private String address;
		private String city;
		private String country;
		private String postalCode;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class TimelineEntry {
		private String status;
		private Instant at;
		private String note;
		private String actorId;
	}
}
