package com.attia.advanced_auth_api.catalog;

import com.attia.advanced_auth_api.catalog.CatalogDtos.CategoryOrderRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.CategoryRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.CategoryView;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** N-01 … N-06 (BACKEND-API.md section 5.N). */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/categories")
public class CategoryController {
	private final CategoryService categories;
	private final StoreAccessService access;

	public CategoryController(CategoryService categories, StoreAccessService access) {
		this.categories = categories;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<List<CategoryView>>> list(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", categories.list(storeId)));
	}

	@GetMapping("/{categoryId}")
	public ResponseEntity<ApiResponse<CategoryView>> get(@PathVariable String storeId,
			@PathVariable String categoryId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", categories.getView(storeId, categoryId)));
	}

	@PostMapping
	public ResponseEntity<ApiResponse<CategoryView>> create(@PathVariable String storeId,
			@RequestBody CategoryRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Category created",
				categories.create(storeId, user.getId(), request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PutMapping("/{categoryId}")
	public ResponseEntity<ApiResponse<CategoryView>> update(@PathVariable String storeId,
			@PathVariable String categoryId, @RequestBody CategoryRequest request, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Category updated", categories.update(storeId, user.getId(),
				categoryId, request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PatchMapping("/order")
	public ResponseEntity<ApiResponse<List<CategoryView>>> reorder(@PathVariable String storeId,
			@RequestBody CategoryOrderRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Order saved", categories.reorder(storeId, user.getId(),
				request.getIds(), ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@DeleteMapping("/{categoryId}")
	public ResponseEntity<Void> delete(@PathVariable String storeId, @PathVariable String categoryId,
			@RequestParam(name = "moveTo", required = false) String moveTo, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		categories.delete(storeId, user.getId(), categoryId, moveTo, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
