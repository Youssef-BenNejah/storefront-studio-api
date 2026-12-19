package com.attia.advanced_auth_api.order;

import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * The server twin of {@code calculateCart} in {@code src/lib/commerce/cart.ts}. Same rules, same order:
 * a coupon counts only if it is active, the subtotal reaches its minimum, its usage limit is 0 (unlimited) or not
 * used up, and it has not expired; shipping is free for pickup, a cart worth at least {@code freeShippingOver} after
 * the discount, or an eligible shipping coupon; tax is charged on {@code subtotal - discount}. Comparisons use the
 * unrounded discount like the browser does; the amounts that leave this class are rounded to cents.
 */
@Component
public class PricingService {
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final int WORK_SCALE = 8;

	/** Store settings the maths needs. */
	public record Rates(BigDecimal shippingFlatRate, BigDecimal freeShippingOver, BigDecimal taxRate) {
		public static Rates of(double shippingFlatRate, double freeShippingOver, double taxRate) {
			return new Rates(BigDecimal.valueOf(shippingFlatRate), BigDecimal.valueOf(freeShippingOver),
					BigDecimal.valueOf(taxRate));
		}
	}

	public record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal shipping, BigDecimal tax,
			BigDecimal total, BigDecimal freeShippingRemaining, boolean couponApplied, String couponReason) {
	}

	/**
	 * @param subtotal  sum of {@code price * quantity}
	 * @param lineCount number of cart lines (an empty cart ships for free)
	 * @param coupon    the matched discount, or {@code null}
	 * @param pickup    collect in store: no shipping fee
	 */
	public Totals compute(BigDecimal subtotal, int lineCount, DiscountDocument coupon, Rates rates, boolean pickup,
			Instant now) {
		String reason = coupon == null ? null : ineligibleReason(coupon, subtotal, now);
		boolean eligible = coupon != null && reason == null;
		BigDecimal discount = BigDecimal.ZERO;
		if (eligible) {
			BigDecimal value = coupon.getValue() == null ? BigDecimal.ZERO : coupon.getValue();
			discount = switch (coupon.getType() == null ? "" : coupon.getType()) {
				case "percentage" -> subtotal.multiply(value).divide(HUNDRED, WORK_SCALE, RoundingMode.HALF_UP);
				case "fixed" -> subtotal.min(value);
				default -> BigDecimal.ZERO;
			};
		}
		BigDecimal afterDiscount = subtotal.subtract(discount);
		boolean freeShipping = afterDiscount.compareTo(rates.freeShippingOver()) >= 0
				|| (eligible && "shipping".equals(coupon.getType()));
		BigDecimal shipping = lineCount == 0 || pickup || freeShipping ? BigDecimal.ZERO : rates.shippingFlatRate();
		BigDecimal taxBase = afterDiscount.max(BigDecimal.ZERO);
		BigDecimal tax = taxBase.multiply(rates.taxRate()).divide(HUNDRED, WORK_SCALE, RoundingMode.HALF_UP);
		BigDecimal remaining = rates.freeShippingOver().subtract(subtotal).add(discount).max(BigDecimal.ZERO);

		BigDecimal roundedDiscount = cents(discount);
		BigDecimal roundedTax = cents(tax);
		BigDecimal roundedSubtotal = cents(subtotal);
		BigDecimal roundedShipping = cents(shipping);
		BigDecimal total = roundedSubtotal.subtract(roundedDiscount).add(roundedShipping).add(roundedTax)
				.max(BigDecimal.ZERO);
		return new Totals(roundedSubtotal, roundedDiscount, roundedShipping, roundedTax, cents(total), cents(remaining),
				eligible, reason);
	}

	/** {@code null} when the coupon applies, otherwise the {@code COUPON_*} code that says why not. */
	public String ineligibleReason(DiscountDocument coupon, BigDecimal subtotal, Instant now) {
		if (!coupon.isActive()) {
			return ErrorCode.COUPON_INACTIVE;
		}
		if (coupon.getExpiresAt() != null && !coupon.getExpiresAt().isAfter(now)) {
			return ErrorCode.COUPON_EXPIRED;
		}
		BigDecimal minimum = coupon.getMinimum() == null ? BigDecimal.ZERO : coupon.getMinimum();
		if (subtotal.compareTo(minimum) < 0) {
			return ErrorCode.COUPON_MIN_NOT_MET;
		}
		if (coupon.getUsageLimit() != 0 && coupon.getUsed() >= coupon.getUsageLimit()) {
			return ErrorCode.COUPON_LIMIT_REACHED;
		}
		return null;
	}

	public static BigDecimal cents(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}
}
