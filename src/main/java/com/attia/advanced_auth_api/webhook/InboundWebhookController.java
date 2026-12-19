package com.attia.advanced_auth_api.webhook;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * W-10 (payments), W-11 (domains) and W-12 (mail bounces and complaints). No sign-in: the caller proves itself with
 * {@code X-Signature: sha256=<hmac of the raw body>} made with the provider's shared secret. A provider with no
 * configured secret does not exist as far as these routes are concerned (404), and an unsigned call is never applied.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
public class InboundWebhookController {
	private final WebhookProperties props;
	private final InboundWebhookService inbound;
	private final ObjectMapper mapper = new ObjectMapper();

	public InboundWebhookController(WebhookProperties props, InboundWebhookService inbound) {
		this.props = props;
		this.inbound = inbound;
	}

	@PostMapping("/payments/{provider}")
	public ResponseEntity<ApiResponse<Map<String, Object>>> payments(@PathVariable String provider,
			@RequestHeader(name = "X-Signature", required = false) String signature, @RequestBody byte[] body) {
		JsonNode json = verified(provider, signature, body);
		return ResponseEntity.ok(ApiResponse.success("OK", inbound.payment(provider(provider), json)));
	}

	@PostMapping("/domains/{provider}")
	public ResponseEntity<ApiResponse<Map<String, Object>>> domains(@PathVariable String provider,
			@RequestHeader(name = "X-Signature", required = false) String signature, @RequestBody byte[] body) {
		JsonNode json = verified(provider, signature, body);
		return ResponseEntity.ok(ApiResponse.success("OK", inbound.domain(provider(provider), json)));
	}

	@PostMapping("/mail/{provider}")
	public ResponseEntity<ApiResponse<Map<String, Object>>> mail(@PathVariable String provider,
			@RequestHeader(name = "X-Signature", required = false) String signature, @RequestBody byte[] body) {
		JsonNode json = verified(provider, signature, body);
		return ResponseEntity.ok(ApiResponse.success("OK", inbound.mail(provider(provider), json)));
	}

	private static String provider(String raw) {
		return raw.toLowerCase(Locale.ROOT);
	}

	private JsonNode verified(String provider, String signature, byte[] body) {
		String secret = props.getInboundSecrets().get(provider(provider));
		if (secret == null || secret.isBlank()) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Unknown provider");
		}
		if (!WebhookSigner.matches(WebhookSigner.signBody(secret, body), signature)) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED, "Invalid signature");
		}
		try {
			JsonNode json = mapper.readTree(body);
			if (json == null || !json.isObject()) {
				throw new IOException("not an object");
			}
			return json;
		} catch (IOException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "The body must be a JSON object");
		}
	}
}
