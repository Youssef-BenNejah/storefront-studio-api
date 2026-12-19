package com.attia.advanced_auth_api.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * T-20 must equal {@code calculateCart} in the frontend. The expected numbers in {@code parity/cart-cases.json} were
 * produced by running the real TypeScript function (see {@code src/test/cart-fixtures.test.ts} in the frontend,
 * which keeps its copy of the file honest). Amounts leave the server rounded to cents, the browser keeps floats,
 * so the tolerance is one cent.
 */
class PricingParityTest {
	private static final BigDecimal CENT = new BigDecimal("0.011");
	private final PricingService pricing = new PricingService();

	static Stream<Arguments> cases() throws Exception {
		try (InputStream in = PricingParityTest.class.getResourceAsStream("/parity/cart-cases.json")) {
			JsonNode root = new ObjectMapper().readTree(in);
			List<Arguments> out = new ArrayList<>();
			root.forEach(c -> out.add(Arguments.of(c.get("name").asText(), c)));
			return out.stream();
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("cases")
	void serverTotalsEqualTheBrowserTotals(String name, JsonNode c) {
		Map<String, BigDecimal> prices = new HashMap<>();
		c.get("products").forEach(p -> prices.put(p.get("id").asText(), p.get("price").decimalValue()));
		BigDecimal subtotal = BigDecimal.ZERO;
		for (JsonNode line : c.get("lines")) {
			subtotal = subtotal.add(prices.get(line.get("productId").asText())
					.multiply(BigDecimal.valueOf(line.get("quantity").asInt())));
		}
		DiscountDocument coupon = null;
		JsonNode k = c.get("coupon");
		if (k != null && !k.isNull()) {
			coupon = DiscountDocument.builder().id("507f1f77bcf86cd799439011").code("TEST")
					.type(k.get("type").asText()).value(k.get("value").decimalValue())
					.minimum(k.get("minimum").decimalValue()).usageLimit(k.get("usageLimit").asInt())
					.used(k.get("used").asInt()).active(k.get("active").asBoolean())
					.expiresAt(k.get("expiresInHours").isNull() ? null
							: Instant.now().plusSeconds(k.get("expiresInHours").asLong() * 3600))
					.build();
		}
		JsonNode s = c.get("settings");
		PricingService.Totals got = pricing.compute(subtotal, c.get("lines").size(), coupon,
				PricingService.Rates.of(s.get("shippingFlatRate").asDouble(), s.get("freeShippingOver").asDouble(),
						s.get("taxRate").asDouble()), "pickup".equals(c.get("delivery").asText()), Instant.now());
		JsonNode want = c.get("expected");
		assertThat(got.subtotal()).as("subtotal").isCloseTo(want.get("subtotal").decimalValue(),
				org.assertj.core.data.Offset.offset(CENT));
		assertThat(got.discount()).as("discount").isCloseTo(want.get("discount").decimalValue(),
				org.assertj.core.data.Offset.offset(CENT));
		assertThat(got.shipping()).as("shipping").isCloseTo(want.get("shipping").decimalValue(),
				org.assertj.core.data.Offset.offset(CENT));
		assertThat(got.tax()).as("tax").isCloseTo(want.get("tax").decimalValue(),
				org.assertj.core.data.Offset.offset(CENT));
		// subtotal, discount and tax are each rounded to a cent, so the total may differ by up to two cents
		assertThat(got.total()).as("total").isCloseTo(want.get("total").decimalValue(),
				org.assertj.core.data.Offset.offset(new BigDecimal("0.021")));
		assertThat(got.freeShippingRemaining()).as("freeShippingRemaining").isCloseTo(
				want.get("freeShippingRemaining").decimalValue(), org.assertj.core.data.Offset.offset(CENT));
	}
}
