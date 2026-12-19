package com.attia.advanced_auth_api.order;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;

/** Request and response shapes of the T-20/T-30/T-31 (storefront) and L-* (admin) endpoints. */
public final class OrderDtos {
	private OrderDtos() {
	}

	/** One cart line as the client sends it; prices are never accepted. */
	@Data
	public static class LineRequest {
		private String productId;
		private Integer quantity;
		private Map<String, String> selections = new LinkedHashMap<>();
	}

	/** T-30 body (also L-03 for staff). {@code expectedTotal} is optional: a mismatch answers 422 PRICE_CHANGED. */
	@Data
	public static class PlaceOrderRequest {
		private String name;
		private String email;
		private String phone;
		private String address;
		private String city;
		private String postalCode;
		private String country;
		private String payment;
		private String delivery;
		private String couponCode;
		private List<LineRequest> lines = new ArrayList<>();
		private String notes;
		private Boolean marketingOptIn;
		private Boolean acceptTerms;
		private BigDecimal expectedTotal;
	}

	/** T-20 body. */
	@Data
	public static class PriceRequest {
		private List<LineRequest> lines = new ArrayList<>();
		private String couponCode;
		private String delivery;
		private String country;
	}

	public record PricedLineView(String productId, String title, BigDecimal price, int quantity, BigDecimal lineTotal,
			boolean available, int maxQuantity, List<String> warnings) {
	}

	public record CouponView(String code, String type, boolean applied, String reason) {
	}

	public record PriceView(List<PricedLineView> lines, BigDecimal subtotal, BigDecimal discount, BigDecimal shipping,
			BigDecimal tax, BigDecimal total, BigDecimal freeShippingRemaining, CouponView coupon, String currency) {
	}

	public record PaymentView(String method, String status, String next) {
	}

	/** T-30 response. */
	public record PlacedOrder(String orderId, String number, String status, BigDecimal total, String currency,
			String trackingUrl, PaymentView payment) {
	}

	public record LineView(String productId, String title, BigDecimal price, int quantity,
			Map<String, String> selections, String sku, String image) {
	}

	public record TimelineView(String status, Instant at, String note) {
	}

	public record AddressView(String address, String city, String country, String postalCode) {
	}

	public record CustomerSummary(String id, String name, String email, String phone, int ordersCount,
			BigDecimal totalSpent) {
	}

	/** Admin view (L-01/L-02): everything, including internal notes. */
	public record OrderView(String id, String number, String status, String paymentMethod, String paymentStatus,
			String delivery, String customerId, String customerName, String email, String phone,
			List<LineView> lines, AddressView shippingAddress, BigDecimal subtotal, BigDecimal discount,
			BigDecimal shipping, BigDecimal tax, BigDecimal total, BigDecimal refundedAmount, String coupon,
			String currency, List<TimelineView> timeline, String internalNote, String customerNote,
			String trackingNumber, String carrier, String source, boolean unread, Instant placedAt,
			Instant updatedAt, CustomerSummary customer) {
	}

	/** Guest view (T-31): no internal notes, no ids of other systems. */
	public record PublicOrderView(String orderId, String number, String status, String paymentMethod,
			String paymentStatus, String delivery, String customerName, String email, List<LineView> lines,
			AddressView shippingAddress, BigDecimal subtotal, BigDecimal discount, BigDecimal shipping,
			BigDecimal tax, BigDecimal total, String coupon, String currency, List<TimelineView> timeline,
			String trackingNumber, String carrier, Instant placedAt, boolean cancellable) {
	}

	@Data
	public static class StatusRequest {
		private String status;
		private String note;
	}

	@Data
	public static class OrderPatchRequest {
		private String trackingNumber;
		private String carrier;
		private String internalNote;
		private String paymentStatus;
	}

	@Data
	public static class NoteRequest {
		private String note;
	}

	@Data
	public static class RefundRequest {
		private BigDecimal amount;
		private String reason;
		private Boolean restock;
	}

	@Data
	public static class BulkRequest {
		private List<String> ids = new ArrayList<>();
		private String action;
		private JsonNode payload;
	}

	public record BulkFailure(String id, String code) {
	}

	public record BulkResult(String action, List<String> succeeded, List<BulkFailure> failed) {
	}

	public record OrderStats(Map<String, Long> byStatus, long pending, long unreadNew) {
	}

	/** L-01 filters. */
	public record OrderFilter(String status, String paymentStatus, String from, String to, BigDecimal minTotal,
			BigDecimal maxTotal, String customerId, String q, String ids) {
	}

	/** L-01 page plus the chip counts. */
	public record OrderPage(List<OrderView> items, int page, int pageSize, long total, int totalPages,
			Map<String, Long> facets) {
	}

	/** Shipping options of T-36. */
	public record ShippingOption(String id, String label, BigDecimal price, String eta, boolean free) {
	}
}
