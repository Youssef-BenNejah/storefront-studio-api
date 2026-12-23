package com.attia.advanced_auth_api.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.domain.DnsVerifier.Status;
import com.attia.advanced_auth_api.store.DomainValidator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DomainConnectionTest {
	private static final String IP = "203.0.113.10";

	private static DnsVerifier.Result check(Map<String, List<String>> zone) {
		return new JndiDnsVerifier(IP, (name, type) -> zone.getOrDefault(type + " " + name, List.of()))
				.check("shop.com", null);
	}

	@Test
	void twoARecordsAreEnough() {
		assertThat(check(Map.of("A shop.com", List.of(IP), "A www.shop.com", List.of(IP))).status())
				.isEqualTo(Status.VERIFIED);
	}

	@Test
	void saysWhatIsMissingOrLeftOver() {
		assertThat(check(Map.of()).status()).isEqualTo(Status.PENDING);
		DnsVerifier.Result half = check(Map.of("A shop.com", List.of(IP), "A www.shop.com", List.of("9.9.9.9")));
		assertThat(half.status()).isEqualTo(Status.PROPAGATING);
		assertThat(half.detail()).isEqualTo("www points to 9.9.9.9 instead of " + IP + ".");
		assertThat(check(Map.of("A shop.com", List.of("9.9.9.9", IP), "A www.shop.com", List.of(IP))).detail())
				.isEqualTo("Delete the other A record of @ (9.9.9.9).");
		assertThat(check(Map.of("A shop.com", List.of(IP), "AAAA shop.com", List.of("2001:db8::1"), "A www.shop.com",
				List.of(IP))).detail()).isEqualTo("Delete the AAAA record of @ (2001:db8::1).");
	}

	@Test
	void aSilentDnsServerOrAMissingAddressNeverVerifies() {
		assertThat(new JndiDnsVerifier(IP, (name, type) -> null).check("shop.com", null).status())
				.isEqualTo(Status.PENDING);
		assertThat(new JndiDnsVerifier("", (name, type) -> List.of("")).check("shop.com", null).status())
				.isEqualTo(Status.PENDING);
	}

	@Test
	void theServerAddressMustBeAnIpv4() {
		DomainProperties properties = new DomainProperties();
		properties.validate();
		assertThat(properties.isReal()).isFalse();
		assertThat(properties.recordValue()).isEqualTo(DomainProperties.IP_PLACEHOLDER);
		properties.setServerIp(" " + IP + " ");
		properties.validate();
		assertThat(properties.isReal()).isTrue();
		assertThat(properties.edge()).isEqualTo(IP);
		for (String wrong : List.of("300.1.1.1", "my.server.com", "10.0.0")) {
			properties.setServerIp(wrong);
			assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
		}
	}

	@Test
	void wwwIsTheSameStoreAsTheDomainItself() {
		assertThat(DomainValidator.normalize("https://www.Shop.com/")).isEqualTo("shop.com");
		assertThat(DomainValidator.normalize("www.com")).isEqualTo("www.com");
		assertThat(DomainValidator.normalize("shop.com")).isEqualTo("shop.com");
	}
}
