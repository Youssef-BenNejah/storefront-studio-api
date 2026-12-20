package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.design.DesignAdminService.DesignState;
import com.attia.advanced_auth_api.design.DesignAdminService.HistoryEntry;
import com.attia.advanced_auth_api.design.DesignAdminService.PreviewToken;
import com.attia.advanced_auth_api.design.DesignAdminService.PublishResult;
import com.attia.advanced_auth_api.design.DesignAdminService.VersionView;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreAccessService.StoreAccess;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import lombok.Data;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Q-01 … Q-09 (BACKEND-API.md section 5.Q). Reading needs SUPPORT, every write MANAGER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/design")
public class StoreDesignController {
	private final DesignAdminService design;
	private final StoreAccessService access;

	public StoreDesignController(DesignAdminService design, StoreAccessService access) {
		this.design = design;
		this.access = access;
	}

	@Data
	public static class PublishRequest {
		private String note;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<DesignState>> get(@PathVariable String storeId, Authentication authentication) {
		StoreAccess granted = access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		DesignState state = design.state(granted.store());
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (state.draft() != null) {
			response.header(HttpHeaders.ETAG, state.draft().etag());
		}
		return response.body(ApiResponse.success("OK", state));
	}

	@PutMapping("/draft")
	public ResponseEntity<Void> saveDraft(@PathVariable String storeId, @RequestBody DesignConfig config,
			@RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			Authentication authentication) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		String etag = design.saveDraft(granted.store(), user.getId(), config, ifMatch);
		return ResponseEntity.noContent().eTag(etag).build();
	}

	@DeleteMapping("/draft")
	public ResponseEntity<Void> discard(@PathVariable String storeId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		design.discard(storeId);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/publish")
	public ResponseEntity<ApiResponse<PublishResult>> publish(@PathVariable String storeId,
			@RequestBody(required = false) PublishRequest request,
			@RequestParam(name = "force", defaultValue = "false") boolean force, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Published", design.publish(granted.store(), granted.role(),
				user.getId(), request == null ? null : request.getNote(), force, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@GetMapping("/history")
	public ResponseEntity<ApiResponse<List<HistoryEntry>>> history(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", design.history(storeId)));
	}

	@GetMapping("/history/{version}")
	public ResponseEntity<ApiResponse<VersionView>> version(@PathVariable String storeId,
			@PathVariable int version, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", design.version(storeId, version)));
	}

	@PostMapping("/history/{version}/restore")
	public ResponseEntity<ApiResponse<DesignState>> restore(@PathVariable String storeId, @PathVariable int version,
			@RequestParam(name = "publish", defaultValue = "false") boolean publish, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		DesignState state = design.restore(granted.store(), granted.role(), user.getId(), version, publish, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT));
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (state.draft() != null) {
			response.header(HttpHeaders.ETAG, state.draft().etag());
		}
		return response.body(ApiResponse.success("Restored", state));
	}

	@PostMapping("/history/{version}/preview-token")
	public ResponseEntity<ApiResponse<PreviewToken>> previewOfVersion(@PathVariable String storeId,
			@PathVariable int version, Authentication authentication) {
		StoreAccess granted = access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", design.previewToken(granted.store(), version, null)));
	}

	@PatchMapping("/content")
	public ResponseEntity<ApiResponse<PublishResult>> content(@PathVariable String storeId,
			@RequestBody DesignConfig.Content patch, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Published", design.patchContent(granted.store(), user.getId(),
				patch, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@lombok.Data
	public static class ThemeModeRequest {
		private String darkMode;
	}

	/** Q-10 */
	@PutMapping("/sections")
	public ResponseEntity<ApiResponse<PublishResult>> sections(@PathVariable String storeId,
			@RequestBody java.util.List<DesignConfig.Section> sections, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Published", design.patchSections(granted.store(),
				user.getId(), sections, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	/** Q-11 */
	@PatchMapping("/theme-mode")
	public ResponseEntity<ApiResponse<PublishResult>> themeMode(@PathVariable String storeId,
			@RequestBody ThemeModeRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Published", design.patchThemeMode(granted.store(),
				user.getId(), request.getDarkMode(), ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
