package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.DiscountRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductRepository;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.order.OrderDtos.CouponView;
import com.attia.advanced_auth_api.order.OrderDtos.LineRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PriceRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PriceView;
import com.attia.advanced_auth_api.order.OrderDtos.PricedLineView;
import com.attia.advanced_auth_api.order.OrderDtos.ShippingOption;
import com.attia.advanced_auth_api.order.PricingService;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** T-20 (price a cart), T-29 (coupon), T-36 (shipping quote) and T-37 (checkout config). */
@Service
public class CheckoutService {
	private final ProductRepository products;
	private final DiscountRepository discounts;
	private final PricingService pricing;

	public CheckoutService(ProductRepository products, DiscountRepository discounts, PricingService pricing) {
		this.products = products;
		this.discounts = discounts;
		this.pricing = pricing;
	}

	public record CouponCheck(boolean valid, String type, BigDecimal value, BigDecimal discount, String message) {
	}

	public record CheckoutConfig(List<String> paymentMethods, boolean pickupEnabled, String checkoutStyle,
			List<String> countries, double taxRate, String taxLabel, double shippingFlatRate,
			double freeShippingOver, String currency) {
	}

	/** T-20: totals for the cart, same maths as the browser. Unknown or inactive products are flagged, not priced. */
	public PriceView price(StoreDocument store, PriceRequest request) {
		List<LineRequest> input = request == null || request.getLines() == null ? List.of() : request.getLines();
		if (input.size() > 50) {
			throw new Issues().add("lines", "at most 50 lines").asException();
		}
		boolean pickup = "pickup".equalsIgnoreCase(request == null ? null : request.getDelivery());
		StoreDocument.Settings settings = store.getSettings();
		if (pickup && !settings.isPickupEnabled()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.PICKUP_DISABLED,
					"Pickup is not offered by this store");
		}
		List<PricedLineView> lines = new ArrayList<>();
		BigDecimal subtotal = BigDecimal.ZERO;
		int priced = 0;
		for (LineRequest line : input) {
			int quantity = line.getQuantity() == null ? 0 : line.getQuantity();
			if (quantity < 1 || quantity > 99) {
				throw new Issues().add("lines.quantity", "must be between 1 and 99").asException();
			}
			ProductDocument product = line.getProductId() != null && ObjectId.isValid(line.getProductId())
					? products.findByStoreIdAndIdAndDeletedAtIsNull(store.getId(), line.getProductId()).orElse(null)
					: null;
			if (product == null || !"active".equals(product.getStatus())) {
				lines.add(new PricedLineView(line.getProductId(), null, BigDecimal.ZERO, quantity, BigDecimal.ZERO,
						false, 0, List.of("UNAVAILABLE")));
				continue;
			}
			BigDecimal lineTotal = product.getPrice().multiply(BigDecimal.valueOf(quantity));
			subtotal = subtotal.add(lineTotal);
			priced++;
			List<String> warnings = new ArrayList<>();
			boolean enough = product.getStock() >= quantity;
			if (!enough) {
				warnings.add(product.getStock() <= 0 ? "OUT_OF_STOCK" : "INSUFFICIENT_STOCK");
			}
			lines.add(new PricedLineView(product.getId(), product.getTitle(), product.getPrice(), quantity,
					PricingService.cents(lineTotal), enough, Math.min(Math.max(product.getStock(), 0), 99),
					warnings));
		}
		String code = request == null || request.getCouponCode() == null ? ""
				: request.getCouponCode().trim().toUpperCase(Locale.ROOT);
		DiscountDocument coupon = code.isEmpty() ? null : discounts.findByStoreIdAndCode(store.getId(), code)
				.orElse(null);
		PricingService.Totals totals = pricing.compute(subtotal, priced, coupon,
				PricingService.Rates.of(settings.getShippingFlatRate(), settings.getFreeShippingOver(),
						settings.getTaxRate()), pickup, Instant.now());
		CouponView couponView = code.isEmpty() ? null : new CouponView(code, coupon == null ? null : coupon.getType(),
				totals.couponApplied(), coupon == null ? ErrorCode.COUPON_NOT_FOUND : totals.couponReason());
		return new PriceView(lines, totals.subtotal(), totals.discount(), totals.shipping(), totals.tax(),
				totals.total(), totals.freeShippingRemaining(), couponView, store.getIdentity().getCurrency());
	}

	/** T-29: the "Apply" button. A bad code is a 422 with the matching {@code COUPON_*} code. */
	public CouponCheck validateCoupon(StoreDocument store, String rawCode, BigDecimal subtotal,
			List<LineRequest> lines) {
		String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
		if (code.isEmpty()) {
			throw new Issues().add("code", "is required").asException();
		}
		BigDecimal base = subtotal;
		if (lines != null && !lines.isEmpty()) {
			base = BigDecimal.ZERO;
			for (LineRequest line : lines) {
				if (line.getProductId() != null && ObjectId.isValid(line.getProductId())
						&& line.getQuantity() != null && line.getQuantity() > 0) {
					base = base.add(products.findByStoreIdAndIdAndDeletedAtIsNull(store.getId(), line.getProductId())
							.filter(p -> "active".equals(p.getStatus())).map(ProductDocument::getPrice)
							.orElse(BigDecimal.ZERO).multiply(BigDecimal.valueOf(line.getQuantity())));
				}
			}
		}
		if (base == null || base.signum() < 0) {
			throw new Issues().add("subtotal", "must be zero or more").asException();
		}
		DiscountDocument coupon = discounts.findByStoreIdAndCode(store.getId(), code).orElseThrow(
				() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.COUPON_NOT_FOUND,
						"This code does not exist"));
		Instant now = Instant.now();
		String reason = pricing.ineligibleReason(coupon, base, now);
		if (reason != null) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, reason, couponReason(reason));
		}
		StoreDocument.Settings s = store.getSettings();
		BigDecimal discount = pricing.compute(base, 1, coupon, PricingService.Rates.of(s.getShippingFlatRate(),
				s.getFreeShippingOver(), s.getTaxRate()), false, now).discount();
		String message = "shipping".equals(coupon.getType()) ? "Free shipping applied" : "Code applied";
		return new CouponCheck(true, coupon.getType(), coupon.getValue(), discount, message);
	}

	private static String couponReason(String code) {
		return switch (code) {
			case ErrorCode.COUPON_INACTIVE -> "This code is not active";
			case ErrorCode.COUPON_EXPIRED -> "This code has expired";
			case ErrorCode.COUPON_MIN_NOT_MET -> "The cart is below the minimum for this code";
			case ErrorCode.COUPON_LIMIT_REACHED -> "This code has been used the maximum number of times";
			default -> "This code cannot be used";
		};
	}

	/** T-36: flat rate today; zones can plug in here later. */
	public List<ShippingOption> shippingQuote(StoreDocument store, BigDecimal subtotal) {
		StoreDocument.Settings s = store.getSettings();
		BigDecimal base = subtotal == null ? BigDecimal.ZERO : subtotal;
		boolean free = base.compareTo(BigDecimal.valueOf(s.getFreeShippingOver())) >= 0;
		List<ShippingOption> options = new ArrayList<>();
		options.add(new ShippingOption("standard", "Standard delivery",
				free ? BigDecimal.ZERO : PricingService.cents(BigDecimal.valueOf(s.getShippingFlatRate())), "3-5 days",
				free));
		if (s.isPickupEnabled()) {
			options.add(new ShippingOption("pickup", "Pick up in store", BigDecimal.ZERO, "Ready in 24 hours", true));
		}
		return options;
	}

	public CheckoutConfig checkoutConfig(StoreDocument store) {
		StoreDocument.Settings s = store.getSettings();
		String country = store.getIdentity().getCountry();
		return new CheckoutConfig(ReferenceData.acceptedPayments(s.getPaymentMethods()), s.isPickupEnabled(), s.getCheckoutStyle(),
				country == null ? List.of() : List.of(country), s.getTaxRate(), "Tax", s.getShippingFlatRate(),
				s.getFreeShippingOver(), store.getIdentity().getCurrency());
	}

	/** Used by the controller to keep the map type out of its signature. */
	static Map<String, String> selections(Map<String, String> all, String prefix) {
		Map<String, String> out = new java.util.LinkedHashMap<>();
		all.forEach((k, v) -> {
			if (k.startsWith(prefix + "[") && k.endsWith("]")) {
				out.put(k.substring(prefix.length() + 1, k.length() - 1), v);
			}
		});
		return out;
	}
}
