package com.attia.advanced_auth_api.domain;

import jakarta.annotation.PostConstruct;
import java.util.regex.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code domains.*}: the server every client domain points at. Setting the IP switches the domain features from the
 * simulation to real DNS lookups and real certificates.
 */
@ConfigurationProperties(prefix = "domains")
@Getter
@Setter
public class DomainProperties {
	/** Shown instead of the address until SERVER_IP is set, so nobody copies a wrong one into their DNS. */
	public static final String IP_PLACEHOLDER = "YOUR_SERVER_IP";
	private static final Pattern IPV4 = Pattern.compile(
			"^(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)$");

	/** SERVER_IP: the public IPv4 address of the server, the value of both A records. */
	private String serverIp = "";
	/** EDGE_HOST: where the backend reaches the HTTPS front (Caddy) itself; the public IP when empty. */
	private String edgeHost = "";
	private int edgePort = 443;

	@PostConstruct
	void validate() {
		serverIp = serverIp == null ? "" : serverIp.trim();
		edgeHost = edgeHost == null ? "" : edgeHost.trim();
		if (!serverIp.isEmpty() && !IPV4.matcher(serverIp).matches()) {
			throw new IllegalStateException("SERVER_IP must be an IPv4 address such as 203.0.113.10");
		}
	}

	/** True once the server address is known: DNS and certificates are checked for real. */
	public boolean isReal() {
		return serverIp != null && !serverIp.isEmpty();
	}

	public String recordValue() {
		return isReal() ? serverIp : IP_PLACEHOLDER;
	}

	public String edge() {
		return edgeHost == null || edgeHost.isEmpty() ? serverIp : edgeHost;
	}
}
