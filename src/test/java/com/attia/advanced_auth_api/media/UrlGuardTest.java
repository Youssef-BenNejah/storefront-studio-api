package com.attia.advanced_auth_api.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.exception.ApiException;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class UrlGuardTest {
	private final UrlGuard guard = new UrlGuard(new MediaProperties());

	@Test
	void recognisesPrivateAndSpecialAddresses() throws Exception {
		for (String ip : new String[] {"127.0.0.1", "10.1.2.3", "192.168.0.9", "172.16.5.5", "169.254.169.254",
				"100.64.0.1", "0.0.0.0", "224.0.0.1", "::1", "fd00::1", "fe80::1", "255.255.255.255"}) {
			assertThat(UrlGuard.isPrivate(InetAddress.getByName(ip))).as(ip).isTrue();
		}
		for (String ip : new String[] {"8.8.8.8", "1.1.1.1", "151.101.1.1", "2606:4700:4700::1111"}) {
			assertThat(UrlGuard.isPrivate(InetAddress.getByName(ip))).as(ip).isFalse();
		}
	}

	@Test
	void refusesAnythingButHttpsOnAnAllowedHost() {
		for (String url : new String[] {"http://cdn.dummyjson.com/a.png", "ftp://cdn.dummyjson.com/a.png",
				"https://example.org/a.png", "https://cdn.dummyjson.com.evil.io/a.png", "https://127.0.0.1/a.png",
				"https://u:p@cdn.dummyjson.com/a.png", "https://cdn.dummyjson.com:8080/a.png", "", "::::"}) {
			assertThatThrownBy(() -> guard.check(url)).as(url).isInstanceOf(ApiException.class);
		}
	}
}
