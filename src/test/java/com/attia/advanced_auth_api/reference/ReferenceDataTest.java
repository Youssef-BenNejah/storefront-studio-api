package com.attia.advanced_auth_api.reference;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReferenceDataTest {
	@Test
	void enabledPaymentMethodsMatchTheReferenceFile() {
		List<String> enabled = new ArrayList<>();
		new ReferenceData().document("payment-methods").forEach(n -> {
			if (n.get("enabled").asBoolean()) {
				enabled.add(n.get("id").asText());
			}
		});
		assertThat(enabled).containsExactlyElementsOf(ReferenceData.ENABLED_PAYMENT_METHODS);
	}

	@Test
	void acceptedPaymentsDropsDisabledMethodsAndFallsBackToCash() {
		assertThat(ReferenceData.acceptedPayments(List.of("Card", "Cash on delivery")))
				.containsExactly("Cash on delivery");
		assertThat(ReferenceData.acceptedPayments(List.of("Card"))).containsExactly("Cash on delivery");
		assertThat(ReferenceData.acceptedPayments(null)).containsExactly("Cash on delivery");
	}
}
