package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.store.StoreDtos.StoreView;
import com.attia.advanced_auth_api.store.StoreExtrasService.Compared;
import com.attia.advanced_auth_api.store.StoreExtrasService.Duplicated;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.List;
import lombok.Data;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-06 duplicate, F-08 restore, F-11 compare, F-12 thumbnail. */
@RestController
@RequestMapping("/api/v1/stores")
public class StoreExtrasController {
	private final StoreExtrasService extras;

	public StoreExtrasController(StoreExtrasService extras) {
		this.extras = extras;
	}

	@Data
	public static class DuplicateRequest {
		private String mode;
		private String name;
		private StoreDtos.DomainInput domain;
	}

	@Data
	public static class CompareRequest {
		private List<String> storeIds;
	}

	@PostMapping("/{storeId}/duplicate")
	public ResponseEntity<ApiResponse<Duplicated>> duplicate(@PathVariable String storeId,
			@RequestBody DuplicateRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		Duplicated result = extras.duplicate(storeId, user.getId(), request, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.status("store".equals(result.mode()) ? HttpStatus.CREATED : HttpStatus.OK)
				.body(ApiResponse.success(result.mode().equals("store") ? "Store duplicated" : "Draft created",
						result));
	}

	@GetMapping("/deleted")
	public ResponseEntity<ApiResponse<List<StoreExtrasService.DeletedStore>>> deleted(
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK", extras.deleted(user.getId())));
	}

	@PostMapping("/{storeId}/restore")
	public ResponseEntity<ApiResponse<StoreView>> restore(@PathVariable String storeId,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("Store restored", extras.restore(storeId, user.getId(),
				ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping("/compare")
	public ResponseEntity<ApiResponse<Compared>> compare(@RequestBody CompareRequest request,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK", extras.compare(user.getId(), request.getStoreIds())));
	}

	@GetMapping("/{storeId}/thumbnail")
	public ResponseEntity<byte[]> thumbnail(@PathVariable String storeId, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		StoreExtrasService.Thumb thumb = extras.thumbnail(storeId, user.getId());
		return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).eTag("\"" + thumb.etag() + "\"")
				.cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePrivate()).body(thumb.png());
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
