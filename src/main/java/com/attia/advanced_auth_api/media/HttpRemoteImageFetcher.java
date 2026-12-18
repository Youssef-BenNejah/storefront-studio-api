package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Plain JDK client: redirects are not followed (a redirect could leave the allow-list), 10 s timeout. */
@Component
public class HttpRemoteImageFetcher implements RemoteImageFetcher {
	private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
			.connectTimeout(Duration.ofSeconds(10)).build();

	@Override
	public Fetched fetch(URI uri, long maxBytes) {
		try {
			HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
					.header("Accept", "image/*").GET().build();
			HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
			if (response.statusCode() != 200) {
				throw bad("The remote server answered " + response.statusCode());
			}
			try (InputStream in = response.body()) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buffer = new byte[8192];
				int read;
				while ((read = in.read(buffer)) != -1) {
					out.write(buffer, 0, read);
					if (out.size() > maxBytes) {
						throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE,
								"The remote image is larger than " + (maxBytes / 1024 / 1024) + " MB");
					}
				}
				String type = response.headers().firstValue("Content-Type").orElse("");
				return new Fetched(out.toByteArray(), type);
			}
		} catch (IOException ex) {
			throw bad("The remote image could not be downloaded");
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw bad("The download was interrupted");
		}
	}

	private static ApiException bad(String message) {
		return new ApiException(HttpStatus.BAD_GATEWAY, ErrorCode.BAD_REQUEST, message);
	}
}
