package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.config.RateLimitRule;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.service.RateLimitService;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreResult;
import com.attia.advanced_auth_api.store.StoreDtos.DeleteStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.PatchIdentityRequest;
import com.attia.advanced_auth_api.store.StoreDtos.PatchLocaleRequest;
import com.attia.advanced_auth_api.store.StoreDtos.SlugAvailability;
import com.attia.advanced_auth_api.store.StoreDtos.StoreSummary;
import com.attia.advanced_auth_api.store.StoreDtos.StoreView;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-01 … F-10: the caller's stores (BACKEND-API.md section 5.F). */
@RestController
@RequestMapping("/api/v1/stores")
public class StoreController {
	private static final RateLimitRule CREATE_LIMIT = new RateLimitRule("store-create", "/api/v1/stores", 5,
			Duration.ofHours(1), false);
	private static final Set<String> SORT_FIELDS = Set.of("createdAt", "name", "status", "slug");

	private final StoreService storeService;
	private final RateLimitService rateLimitService;

	public StoreController(StoreService storeService, RateLimitService rateLimitService) {
		this.storeService = storeService;
		this.rateLimitService = rateLimitService;
	}

	@PostMapping
	public ResponseEntity<ApiResponse<CreateStoreResult>> create(
			@RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
			@RequestHeader(name = "X-Provisioning-Mode", required = false) String provisioningMode,
			@RequestBody CreateStoreRequest request,
			Authentication authentication,
			HttpServletRequest http) {
		if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
					"The Idempotency-Key header is required (1-100 characters)");
		}
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		OptionalLong wait = rateLimitService.peek(CREATE_LIMIT, user.getId());
		if (wait.isPresent()) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
					"Too many stores created, try again later", wait.getAsLong());
		}
		StoreService.Created created = storeService.create(user.getId(), request, idempotencyKey.trim(),
				clientIp(http), http.getHeader(HttpHeaders.USER_AGENT), "instant".equalsIgnoreCase(provisioningMode));
		ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.ACCEPTED);
		if (created.replayed()) {
			response.header("Idempotent-Replayed", "true");
		} else {
			// only stores that were really created count against the 5 / hour limit
			rateLimitService.tryConsume(CREATE_LIMIT, user.getId());
		}
		return response.body(ApiResponse.success("Store created", created.result()));
	}

	@GetMapping
	public ResponseEntity<ApiResponse<PageResponse<StoreView>>> list(
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "q", required = false) String q,
			PageRequestParams params,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK",
				storeService.list(user.getId(), status, q, params.toPageable(SORT_FIELDS))));
	}

	@GetMapping("/slug-available")
	public ResponseEntity<ApiResponse<SlugAvailability>> slugAvailable(@RequestParam("slug") String slug) {
		return ResponseEntity.ok(ApiResponse.success("OK", storeService.slugAvailable(slug)));
	}

	@GetMapping("/{storeId}")
	public ResponseEntity<ApiResponse<StoreView>> get(@PathVariable String storeId, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		StoreView view = storeService.get(storeId, user.getId());
		return etag(view, "Store");
	}

	@PatchMapping("/{storeId}")
	public ResponseEntity<ApiResponse<StoreView>> patch(
			@PathVariable String storeId,
			@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@RequestBody PatchIdentityRequest request,
			Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		StoreView view = storeService.patchIdentity(storeId, user.getId(), request, parseVersion(ifMatch),
				clientIp(http), http.getHeader(HttpHeaders.USER_AGENT));
		return etag(view, "Store updated");
	}

	@PatchMapping("/{storeId}/locale")
	public ResponseEntity<ApiResponse<StoreView>> patchLocale(
			@PathVariable String storeId,
			@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@RequestBody PatchLocaleRequest request,
			Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		StoreView view = storeService.patchLocale(storeId, user.getId(), request, parseVersion(ifMatch),
				clientIp(http), http.getHeader(HttpHeaders.USER_AGENT));
		return etag(view, "Store updated");
	}

	@DeleteMapping("/{storeId}")
	public ResponseEntity<Void> delete(
			@PathVariable String storeId,
			@RequestBody(required = false) DeleteStoreRequest request,
			Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		storeService.delete(storeId, user.getId(), request, clientIp(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/{storeId}/summary")
	public ResponseEntity<ApiResponse<StoreSummary>> summary(@PathVariable String storeId,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK", storeService.summary(storeId, user.getId())));
	}

	private static ResponseEntity<ApiResponse<StoreView>> etag(StoreView view, String message) {
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (view.version() != null) {
			response.eTag("\"" + view.version() + "\"");
		}
		return response.body(ApiResponse.success(message, view));
	}

	private static Long parseVersion(String ifMatch) {
		if (ifMatch == null || ifMatch.isBlank() || "*".equals(ifMatch.trim())) {
			return null;
		}
		try {
			return Long.parseLong(ifMatch.trim().replace("\"", "").replaceFirst("^W/", ""));
		} catch (NumberFormatException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Malformed If-Match header");
		}
	}

	static String clientIp(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		if (forwarded != null && !forwarded.isBlank()) {
			return forwarded.split(",")[0].trim();
		}
		return request.getRemoteAddr();
	}
}
