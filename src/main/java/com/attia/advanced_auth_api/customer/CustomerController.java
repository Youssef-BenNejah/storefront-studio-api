package com.attia.advanced_auth_api.customer;

import com.attia.advanced_auth_api.catalog.ProductCsv;
import com.attia.advanced_auth_api.customer.CustomerDtos.CustomerRequest;
import com.attia.advanced_auth_api.customer.CustomerDtos.CustomerView;
import com.attia.advanced_auth_api.customer.CustomerDtos.EmailRequest;
import com.attia.advanced_auth_api.customer.CustomerDtos.OrderRef;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** O-01 … O-08 (BACKEND-API.md section 5.O). Reads SUPPORT, writes MANAGER, erase OWNER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/customers")
public class CustomerController {
	private final CustomerService customers;
	private final StoreAccessService access;

	public CustomerController(CustomerService customers, StoreAccessService access) {
		this.customers = customers;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<PageResponse<CustomerView>>> list(@PathVariable String storeId,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "tag", required = false) String tag,
			@RequestParam(name = "marketing", defaultValue = "false") boolean marketing, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(customers.list(storeId, q, tag,
				marketing, params.toPageable(CustomerService.SORT_FIELDS)))));
	}

	@GetMapping("/export")
	public ResponseEntity<byte[]> export(@PathVariable String storeId,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "tag", required = false) String tag,
			@RequestParam(name = "marketing", defaultValue = "false") boolean marketing,
			@RequestParam(name = "format", defaultValue = "csv") String format, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		StringBuilder out = new StringBuilder("\ufeffname,email,phone,address,tags,marketing,orders,totalSpent,")
				.append("lastOrderAt\r\n");
		for (CustomerDocument c : customers.listAll(storeId, q, tag, marketing)) {
			out.append(String.join(",", cell(c.getName()), cell(c.getEmail()), cell(c.getPhone()),
					cell(c.getAddress()), cell(String.join(";", c.getTags())), String.valueOf(c.isMarketingOptIn()),
					String.valueOf(c.getOrdersCount()), c.getTotalSpent().toPlainString(),
					c.getLastOrderAt() == null ? "" : c.getLastOrderAt().toString())).append("\r\n");
		}
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"customers.csv\"")
				.body(out.toString().getBytes(StandardCharsets.UTF_8));
	}

	@GetMapping("/{customerId}")
	public ResponseEntity<ApiResponse<CustomerView>> get(@PathVariable String storeId,
			@PathVariable String customerId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK",
				CustomerService.view(customers.get(storeId, customerId))));
	}

	@GetMapping("/{customerId}/orders")
	public ResponseEntity<ApiResponse<PageResponse<OrderRef>>> orders(@PathVariable String storeId,
			@PathVariable String customerId, PageRequestParams params, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK",
				PageResponse.of(customers.orders(storeId, customerId, params.toPageable()))));
	}

	@PostMapping
	public ResponseEntity<ApiResponse<CustomerView>> create(@PathVariable String storeId,
			@RequestBody CustomerRequest request, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Customer created",
				CustomerService.view(customers.create(storeId, request))));
	}

	@PatchMapping("/{customerId}")
	public ResponseEntity<ApiResponse<CustomerView>> patch(@PathVariable String storeId,
			@PathVariable String customerId, @RequestBody CustomerRequest request, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Customer updated",
				CustomerService.view(customers.update(storeId, customerId, request))));
	}

	@DeleteMapping("/{customerId}")
	public ResponseEntity<Void> erase(@PathVariable String storeId, @PathVariable String customerId,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.OWNER);
		customers.erase(storeId, user.getId(), customerId, ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/{customerId}/email")
	public ResponseEntity<ApiResponse<List<String>>> email(@PathVariable String storeId,
			@PathVariable String customerId, @RequestBody EmailRequest request, Authentication authentication) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		customers.queueEmail(storeId, user.getId(), customerId, request);
		return ResponseEntity.accepted().body(ApiResponse.success("E-mail queued", List.of()));
	}

	private static String cell(String value) {
		return ProductCsv.cell(value);
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
