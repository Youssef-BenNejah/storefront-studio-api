package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.order.OrderDtos.PlaceOrderRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PlacedOrder;
import com.attia.advanced_auth_api.order.OrderDtos.PriceRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PriceView;
import com.attia.advanced_auth_api.order.OrderDtos.PublicOrderView;
import com.attia.advanced_auth_api.order.OrderDtos.LineRequest;
import com.attia.advanced_auth_api.order.OrderDtos.ShippingOption;
import com.attia.advanced_auth_api.order.OrderService;
import com.attia.advanced_auth_api.storefront.CheckoutService.CheckoutConfig;
import com.attia.advanced_auth_api.storefront.CheckoutService.CouponCheck;
import com.attia.advanced_auth_api.store.StoreDocument;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.Data;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** T-20, T-29 … T-37: pricing, coupons, checkout and the guest order page. Never cached. */
@RestController
@RequestMapping("/api/v1/public/stores/{storeKey}")
public class CheckoutController {
	private static final String NO_STORE = "no-store";

	private final StorefrontService storefront;
	private final CheckoutService checkout;
	private final OrderService orders;
	private final PublicCache cache;
	private final AppProperties app;

	public CheckoutController(StorefrontService storefront, CheckoutService checkout, OrderService orders,
			PublicCache cache, AppProperties app) {
		this.storefront = storefront;
		this.checkout = checkout;
		this.orders = orders;
		this.cache = cache;
		this.app = app;
	}

	@Data
	public static class CouponRequest {
		private String code;
		private BigDecimal subtotal;
		private List<LineRequest> lines = new ArrayList<>();
	}

	@Data
	public static class EmailRequest {
		private String email;
	}

	@Data
	public static class IntentRequest {
		private String orderId;
	}

	@Data
	public static class SimulateRequest {
		private String orderId;
		private String outcome;
	}

	private StoreDocument store(String key, String domain) {
		return storefront.resolve(key, domain);
	}

	@PostMapping("/cart/price")
	public ResponseEntity<ApiResponse<PriceView>> price(@PathVariable String storeKey,
			@RequestBody PriceRequest body, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		return noStore(ApiResponse.success("OK", checkout.price(store(storeKey, domain), body)));
	}

	@PostMapping("/coupons/validate")
	public ResponseEntity<ApiResponse<CouponCheck>> coupon(@PathVariable String storeKey,
			@RequestBody CouponRequest body, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		return noStore(ApiResponse.success("OK", checkout.validateCoupon(store(storeKey, domain), body.getCode(),
				body.getSubtotal(), body.getLines())));
	}

	@GetMapping("/shipping/quote")
	public ResponseEntity<ApiResponse<List<ShippingOption>>> shipping(@PathVariable String storeKey,
			@RequestParam(name = "country", required = false) String country,
			@RequestParam(name = "postalCode", required = false) String postalCode,
			@RequestParam(name = "subtotal", required = false) BigDecimal subtotal,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		return noStore(ApiResponse.success("OK", checkout.shippingQuote(store(storeKey, domain), subtotal)));
	}

	@GetMapping("/checkout/config")
	public ResponseEntity<ApiResponse<CheckoutConfig>> config(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cache.respond(request, checkout.checkoutConfig(store(storeKey, domain)));
	}

	/** T-30. The same Idempotency-Key and body answer with the original order; a different body is a 422. */
	@PostMapping("/orders")
	public ResponseEntity<ApiResponse<PlacedOrder>> place(@PathVariable String storeKey,
			@RequestBody PlaceOrderRequest body,
			@RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest http) {
		StoreDocument store = store(storeKey, domain);
		OrderService.Placed placed = orders.place(store, body, idempotencyKey, false, null, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT));
		ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED)
				.header(HttpHeaders.CACHE_CONTROL, NO_STORE);
		if (placed.replayed()) {
			response.header("Idempotent-Replayed", "true");
		}
		return response.body(ApiResponse.success("Order placed", orders.placedView(store, placed.order())));
	}

	/** T-31: the order page for a guest, found by number and the e-mail used at checkout. */
	@GetMapping("/orders/{number}")
	public ResponseEntity<ApiResponse<PublicOrderView>> lookup(@PathVariable String storeKey,
			@PathVariable String number, @RequestParam(name = "email", required = false) String email,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		StoreDocument store = store(storeKey, domain);
		OrderDocument order = orders.lookup(store.getId(), number, email);
		return noStore(ApiResponse.success("OK", orders.publicView(order)));
	}

	/** T-33: the shopper cancels while the order is pending. */
	@PostMapping("/orders/{number}/cancel")
	public ResponseEntity<ApiResponse<PublicOrderView>> cancel(@PathVariable String storeKey,
			@PathVariable String number, @RequestBody EmailRequest body,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		StoreDocument store = store(storeKey, domain);
		return noStore(ApiResponse.success("Order cancelled",
				orders.publicView(orders.cancelAsCustomer(store, number, body.getEmail()))));
	}

	/** T-34: no gateway is wired; with DEMO_MODE the answer says so, otherwise the route does not exist. */
	@PostMapping("/payments/intent")
	public ResponseEntity<ApiResponse<Map<String, Object>>> intent(@PathVariable String storeKey,
			@RequestBody IntentRequest body, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		requireDemo();
		StoreDocument store = store(storeKey, domain);
		orders.find(store.getId(), body.getOrderId());
		return noStore(ApiResponse.success("OK", Map.of("simulated", true)));
	}

	/** T-35: demo only, marks the order paid or leaves it pending. */
	@PostMapping("/payments/simulate")
	public ResponseEntity<ApiResponse<PublicOrderView>> simulate(@PathVariable String storeKey,
			@RequestBody SimulateRequest body, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		requireDemo();
		StoreDocument store = store(storeKey, domain);
		return noStore(ApiResponse.success("OK", orders.publicView(orders.simulatePayment(store.getId(),
				body.getOrderId(), body.getOutcome()))));
	}

	private void requireDemo() {
		if (!app.isDemoMode()) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Resource not found");
		}
	}

	private static <T> ResponseEntity<T> noStore(T body) {
		return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE).body(body);
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
