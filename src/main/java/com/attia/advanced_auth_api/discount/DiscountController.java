package com.attia.advanced_auth_api.discount;

import com.attia.advanced_auth_api.customer.CustomerDtos.OrderRef;
import com.attia.advanced_auth_api.customer.CustomerService;
import com.attia.advanced_auth_api.discount.DiscountDtos.ActiveRequest;
import com.attia.advanced_auth_api.discount.DiscountDtos.DiscountRequest;
import com.attia.advanced_auth_api.discount.DiscountDtos.DiscountView;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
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

/** P-01 … P-07 (BACKEND-API.md section 5.P). Reads SUPPORT, writes MANAGER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/discounts")
public class DiscountController {
	private final DiscountService discounts;
	private final CustomerService customers;
	private final StoreAccessService access;

	public DiscountController(DiscountService discounts, CustomerService customers, StoreAccessService access) {
		this.discounts = discounts;
		this.customers = customers;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<PageResponse<DiscountView>>> list(@PathVariable String storeId,
			@RequestParam(name = "active", required = false) Boolean active,
			@RequestParam(name = "expired", required = false) Boolean expired,
			@RequestParam(name = "q", required = false) String q, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(discounts.list(storeId, active, expired,
				q, params.toPageable(DiscountService.SORT_FIELDS)))));
	}

	@GetMapping("/{discountId}")
	public ResponseEntity<ApiResponse<DiscountView>> get(@PathVariable String storeId,
			@PathVariable String discountId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK",
				DiscountService.view(discounts.get(storeId, discountId))));
	}

	@PostMapping
	public ResponseEntity<ApiResponse<DiscountView>> create(@PathVariable String storeId,
			@RequestBody DiscountRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Discount created",
				DiscountService.view(discounts.create(storeId, user.getId(), request, ip(http),
						http.getHeader(HttpHeaders.USER_AGENT)))));
	}

	@PutMapping("/{discountId}")
	public ResponseEntity<ApiResponse<DiscountView>> update(@PathVariable String storeId,
			@PathVariable String discountId, @RequestBody DiscountRequest request, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Discount updated", DiscountService.view(discounts.update(
				storeId, user.getId(), discountId, request, ip(http), http.getHeader(HttpHeaders.USER_AGENT)))));
	}

	@PatchMapping("/{discountId}/active")
	public ResponseEntity<ApiResponse<DiscountView>> active(@PathVariable String storeId,
			@PathVariable String discountId, @RequestBody ActiveRequest request, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Discount updated", DiscountService.view(discounts.setActive(
				storeId, user.getId(), discountId, request.getActive(), ip(http),
				http.getHeader(HttpHeaders.USER_AGENT)))));
	}

	@DeleteMapping("/{discountId}")
	public ResponseEntity<Void> delete(@PathVariable String storeId, @PathVariable String discountId,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		discounts.delete(storeId, user.getId(), discountId, ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/{discountId}/usage")
	public ResponseEntity<ApiResponse<PageResponse<OrderRef>>> usage(@PathVariable String storeId,
			@PathVariable String discountId, PageRequestParams params, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		String code = discounts.get(storeId, discountId).getCode();
		return ResponseEntity.ok(ApiResponse.success("OK",
				PageResponse.of(customers.ordersByCoupon(storeId, code, params.toPageable()))));
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
