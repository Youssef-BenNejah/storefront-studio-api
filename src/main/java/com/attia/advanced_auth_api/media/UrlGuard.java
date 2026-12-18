package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * SSRF guard for J-08: https only, host on the allow-list, no credentials or odd ports, and every address the
 * host resolves to must be public (no loopback, private, link-local, multicast or carrier-grade NAT ranges).
 */
@Component
public class UrlGuard {
	private final MediaProperties properties;

	public UrlGuard(MediaProperties properties) {
		this.properties = properties;
	}

	public URI check(String raw) {
		URI uri;
		try {
			uri = URI.create(raw == null ? "" : raw.trim());
		} catch (IllegalArgumentException ex) {
			throw refuse("The url is not valid");
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
			throw refuse("Only https urls can be imported");
		}
		if (uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
			throw refuse("The url must not contain credentials or a custom port");
		}
		String host = uri.getHost().toLowerCase(Locale.ROOT);
		if (properties.getImportHosts().stream().noneMatch(host::equals)) {
			throw refuse("Images can only be imported from: " + String.join(", ", properties.getImportHosts()));
		}
		try {
			for (InetAddress address : InetAddress.getAllByName(host)) {
				if (isPrivate(address)) {
					throw refuse("The host resolves to a private address");
				}
			}
		} catch (UnknownHostException ex) {
			throw refuse("The host could not be resolved");
		}
		return uri;
	}

	static boolean isPrivate(InetAddress a) {
		if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
				|| a.isMulticastAddress()) {
			return true;
		}
		byte[] b = a.getAddress();
		if (a instanceof Inet4Address) {
			int first = b[0] & 0xff;
			int second = b[1] & 0xff;
			return first == 0 || (first == 100 && second >= 64 && second <= 127) || first >= 240;
		}
		return (b[0] & 0xfe) == 0xfc;
	}

	private static ApiException refuse(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, message);
	}
}
