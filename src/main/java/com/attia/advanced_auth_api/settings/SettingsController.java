package com.attia.advanced_auth_api.settings;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.settings.SettingsService.CommerceRequest;
import com.attia.advanced_auth_api.settings.SettingsService.GeneralRequest;
import com.attia.advanced_auth_api.settings.SettingsService.PageOrderRequest;
import com.attia.advanced_auth_api.settings.SettingsService.PageRequest;
import com.attia.advanced_auth_api.settings.SettingsService.PageView;
import com.attia.advanced_auth_api.settings.SettingsService.SettingsView;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R-01 … R-06 (BACKEND-API.md section 5.R). Reading needs SUPPORT, writing MANAGER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/settings")
public class SettingsController {
	private final SettingsService settings;
	private final StoreAccessService access;

	public SettingsController(SettingsService settings, StoreAccessService access) {
		this.settings = settings;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<SettingsView>> get(@PathVariable String storeId, Authentication authentication) {
		return ResponseEntity.ok(ApiResponse.success("OK", settings.get(store(storeId, authentication,
				StoreRole.SUPPORT))));
	}

	@PatchMapping("/general")
	public ResponseEntity<ApiResponse<SettingsView>> general(@PathVariable String storeId,
			@RequestBody GeneralRequest request, Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Saved", settings.general(store(storeId, authentication,
				StoreRole.MANAGER), user(authentication), request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PatchMapping("/commerce")
	public ResponseEntity<ApiResponse<SettingsView>> commerce(@PathVariable String storeId,
			@RequestBody CommerceRequest request, Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Saved", settings.commerce(store(storeId, authentication,
				StoreRole.MANAGER), user(authentication), request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@GetMapping("/pages")
	public ResponseEntity<ApiResponse<List<PageView>>> pages(@PathVariable String storeId,
			Authentication authentication) {
		return ResponseEntity.ok(ApiResponse.success("OK", settings.pages(store(storeId, authentication,
				StoreRole.SUPPORT))));
	}

	@PutMapping("/pages/{pageId}")
	public ResponseEntity<ApiResponse<PageView>> putPage(@PathVariable String storeId, @PathVariable String pageId,
			@RequestBody PageRequest request, Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Saved", settings.putPage(store(storeId, authentication,
				StoreRole.MANAGER), user(authentication), pageId, request, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PutMapping("/pages")
	public ResponseEntity<ApiResponse<List<PageView>>> orderPages(@PathVariable String storeId,
			@RequestBody PageOrderRequest request, Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Saved", settings.orderPages(store(storeId, authentication,
				StoreRole.MANAGER), user(authentication), request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	private StoreDocument store(String storeId, Authentication authentication, StoreRole role) {
		return access.require(storeId, user(authentication), role).store();
	}

	private static String user(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
