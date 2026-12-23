package com.attia.advanced_auth_api.domain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.time.Instant;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.springframework.stereotype.Component;

/**
 * Opens {@code https://domain/} on our own HTTPS front and reads the certificate it serves. It always connects to our
 * server, never to the address the domain resolves to, so a domain cannot be used to reach another machine. Caddy
 * orders a missing certificate during this first connection, which is how a new domain gets one.
 */
@Component
public class EdgeProbe {
	private static final int CONNECT_MS = 5_000;

	public record Seen(String issuer, Instant issuedAt, Instant expiresAt, String serial, int status, long ms) {
	}

	private final DomainProperties properties;

	public EdgeProbe(DomainProperties properties) {
		this.properties = properties;
	}

	/** @throws IOException when the front is unreachable or has no valid certificate for the domain */
	public Seen look(String domain, int timeoutMs) throws IOException {
		long started = System.nanoTime();
		try (Socket plain = new Socket()) {
			plain.connect(new InetSocketAddress(properties.edge(), properties.getEdgePort()), CONNECT_MS);
			plain.setSoTimeout(timeoutMs);
			SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
			try (SSLSocket socket = (SSLSocket) factory.createSocket(plain, domain, properties.getEdgePort(), true)) {
				SSLParameters parameters = socket.getSSLParameters();
				parameters.setEndpointIdentificationAlgorithm("HTTPS");
				socket.setSSLParameters(parameters);
				socket.startHandshake();
				X509Certificate certificate = (X509Certificate) socket.getSession().getPeerCertificates()[0];
				socket.getOutputStream().write(("HEAD / HTTP/1.1\r\nHost: " + domain
						+ "\r\nUser-Agent: storefront-health\r\nConnection: close\r\n\r\n")
						.getBytes(StandardCharsets.US_ASCII));
				String line = new BufferedReader(new InputStreamReader(socket.getInputStream(),
						StandardCharsets.US_ASCII)).readLine();
				return new Seen(certificate.getIssuerX500Principal().getName(), certificate.getNotBefore().toInstant(),
						certificate.getNotAfter().toInstant(), certificate.getSerialNumber().toString(16),
						status(line), (System.nanoTime() - started) / 1_000_000);
			}
		}
	}

	private static int status(String line) {
		return line != null && line.matches("HTTP/\\S+ \\d{3}.*") ? Integer.parseInt(line.split(" ")[1]) : 0;
	}
}
