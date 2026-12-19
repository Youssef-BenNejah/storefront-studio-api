package com.attia.advanced_auth_api.webhook;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import com.attia.advanced_auth_api.webhook.WebhookService.Created;
import com.attia.advanced_auth_api.webhook.WebhookService.DeliveryView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R-30 … R-32: the store's outbound webhooks. Listing needs MANAGER, creating and deleting need OWNER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/integrations")
public class IntegrationController {
	public record CreateWebhook(@NotBlank @Size(max = 500) String url, List<String> events) {
	}

	private final WebhookService webhooks;
	private final StoreAccessService access;

	public IntegrationController(WebhookService webhooks, StoreAccessService access) {
		this.webhooks = webhooks;
		this.access = access;
	}

	private static String user(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	@GetMapping
	public ResponseEntity<ApiResponse<Map<String, Object>>> list(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, user(authentication), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", Map.of("webhooks", webhooks.list(storeId), "events",
				WebhookService.EVENTS, "providers", List.of())));
	}

	@PostMapping("/webhooks")
	public ResponseEntity<ApiResponse<Created>> create(@PathVariable String storeId,
			@Valid @RequestBody CreateWebhook body, Authentication authentication, HttpServletRequest request) {
		access.require(storeId, user(authentication), StoreRole.OWNER);
		Created created = webhooks.create(storeId, user(authentication), body.url(), body.events(),
				ip(request), request.getHeader("User-Agent"));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(
				"Copy the signing secret now, it is shown only once", created));
	}

	@DeleteMapping("/webhooks/{id}")
	public ResponseEntity<Void> delete(@PathVariable String storeId, @PathVariable String id,
			Authentication authentication, HttpServletRequest request) {
		access.require(storeId, user(authentication), StoreRole.OWNER);
		webhooks.delete(storeId, user(authentication), id, ip(request), request.getHeader("User-Agent"));
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/webhooks/{id}/deliveries")
	public ResponseEntity<ApiResponse<PageResponse<DeliveryView>>> deliveries(@PathVariable String storeId,
			@PathVariable String id, PageRequestParams params, Authentication authentication) {
		access.require(storeId, user(authentication), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(webhooks.deliveries(storeId, id,
				params.toPageable()))));
	}

	static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
