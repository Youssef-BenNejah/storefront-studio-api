package com.attia.advanced_auth_api.webhook;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * One HTTP/1.1 POST to an address that was already checked. The socket connects to the checked IP itself, so a DNS
 * answer that changes between the check and the connection (rebinding) cannot redirect the delivery. TLS still
 * validates the certificate against the host name and sends it as SNI. No redirects, no connection reuse.
 */
final class PinnedHttp {
	private PinnedHttp() {
	}

	/** Returns the HTTP status code of the receiver. */
	static int post(URI uri, InetAddress address, Map<String, String> headers, String body, int timeoutMillis)
			throws IOException {
		boolean tls = "https".equalsIgnoreCase(uri.getScheme());
		int port = uri.getPort() > 0 ? uri.getPort() : (tls ? 443 : 80);
		String host = uri.getHost();
		Socket plain = new Socket();
		plain.connect(new InetSocketAddress(address, port), Math.min(timeoutMillis, 5000));
		plain.setSoTimeout(timeoutMillis);
		Socket chosen = plain;
		if (tls) {
			SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host,
					port, true);
			SSLParameters params = ssl.getSSLParameters();
			params.setEndpointIdentificationAlgorithm("HTTPS");
			if (!host.contains(":") && !host.matches("[0-9.]+")) {
				params.setServerNames(List.of(new SNIHostName(host)));
			}
			ssl.setSSLParameters(params);
			try {
				ssl.startHandshake();
			} catch (IOException ex) {
				plain.close();
				throw ex;
			}
			chosen = ssl;
		}
		try (Socket socket = chosen) {
			byte[] payload = body.getBytes(StandardCharsets.UTF_8);
			String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
					+ (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
			StringBuilder head = new StringBuilder("POST ").append(path).append(" HTTP/1.1\r\nHost: ").append(host);
			if (uri.getPort() > 0) {
				head.append(':').append(uri.getPort());
			}
			head.append("\r\nConnection: close\r\nContent-Length: ").append(payload.length).append("\r\n");
			headers.forEach((k, v) -> head.append(k).append(": ").append(v.replaceAll("[\r\n]", " ")).append("\r\n"));
			head.append("\r\n");
			OutputStream out = socket.getOutputStream();
			out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
			out.write(payload);
			out.flush();
			return statusOf(new BufferedInputStream(socket.getInputStream()));
		}
	}

	private static int statusOf(InputStream in) throws IOException {
		ByteArrayOutputStream line = new ByteArrayOutputStream();
		int c;
		while ((c = in.read()) != -1 && c != '\n' && line.size() < 512) {
			line.write(c);
		}
		String[] parts = line.toString(StandardCharsets.ISO_8859_1).trim().split(" ");
		if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
			throw new IOException("The receiver did not answer with HTTP");
		}
		try {
			return Integer.parseInt(parts[1]);
		} catch (NumberFormatException ex) {
			throw new IOException("The receiver sent an invalid status line");
		}
	}
}
