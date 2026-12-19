package com.attia.advanced_auth_api.webhook;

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
 * SSRF guard for webhook targets (BACKEND-API.md 9.3): https only (http is allowed just for the tests'
 * loopback receiver), no credentials, and every address the host resolves to must be public. It runs when an
 * endpoint is registered and again right before every delivery.
 */
@Component
public class WebhookUrlGuard {
	private final WebhookProperties properties;

	public WebhookUrlGuard(WebhookProperties properties) {
		this.properties = properties;
	}

	public URI check(String raw) {
		URI uri;
		try {
			uri = URI.create(raw == null ? "" : raw.trim());
		} catch (IllegalArgumentException ex) {
			throw refuse("The url is not valid");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		boolean schemeOk = "https".equals(scheme) || ("http".equals(scheme) && properties.isAllowPrivateTargets());
		if (!schemeOk || uri.getHost() == null) {
			throw refuse("The url must be a valid https address");
		}
		if (uri.getUserInfo() != null) {
			throw refuse("The url must not contain credentials");
		}
		if (properties.isAllowPrivateTargets()) {
			return uri;
		}
		try {
			for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
				if (isPrivate(address)) {
					throw refuse("The host resolves to a private address");
				}
			}
		} catch (UnknownHostException ex) {
			throw refuse("The host could not be resolved");
		}
		return uri;
	}

	/**
	 * The address to connect to: the host is resolved once, every answer must be public, and the caller connects to
	 * the returned IP (so the answer cannot change between this check and the connection).
	 */
	public InetAddress resolve(URI uri) {
		try {
			InetAddress[] all = InetAddress.getAllByName(uri.getHost());
			if (!properties.isAllowPrivateTargets()) {
				for (InetAddress address : all) {
					if (isPrivate(address)) {
						throw refuse("The host resolves to a private address");
					}
				}
			}
			return all[0];
		} catch (UnknownHostException ex) {
			throw refuse("The host could not be resolved");
		}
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
			// 100.64.0.0/10 carrier-grade NAT, 0.0.0.0/8, 192.0.0.0/24, 198.18.0.0/15, 240.0.0.0/4
			return first == 0 || (first == 100 && second >= 64 && second <= 127) || (first == 192 && second == 0
					&& (b[2] & 0xff) == 0) || (first == 198 && (second == 18 || second == 19)) || first >= 240;
		}
		// unique-local fc00::/7
		return (b[0] & 0xfe) == 0xfc;
	}

	private static ApiException refuse(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "url: " + message,
				java.util.List.of(new com.attia.advanced_auth_api.exception.FieldIssue("url", message)));
	}
}
