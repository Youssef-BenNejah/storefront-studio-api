package com.attia.advanced_auth_api.order;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.order.OrderDtos.BulkRequest;
import com.attia.advanced_auth_api.order.OrderDtos.BulkResult;
import com.attia.advanced_auth_api.order.OrderDtos.NoteRequest;
import com.attia.advanced_auth_api.order.OrderDtos.OrderFilter;
import com.attia.advanced_auth_api.order.OrderDtos.OrderPage;
import com.attia.advanced_auth_api.order.OrderDtos.OrderPatchRequest;
import com.attia.advanced_auth_api.order.OrderDtos.OrderStats;
import com.attia.advanced_auth_api.order.OrderDtos.OrderView;
import com.attia.advanced_auth_api.order.OrderDtos.PlaceOrderRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PlacedOrder;
import com.attia.advanced_auth_api.order.OrderDtos.RefundRequest;
import com.attia.advanced_auth_api.order.OrderDtos.StatusRequest;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreAccessService.StoreAccess;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** L-01 … L-13 (BACKEND-API.md section 5.L). Reads and status work need SUPPORT, money and bulk MANAGER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/orders")
public class OrderController {
	private final OrderService orders;
	private final StoreAccessService access;

	public OrderController(OrderService orders, StoreAccessService access) {
		this.orders = orders;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<OrderPage>> list(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "paymentStatus", required = false) String paymentStatus,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to,
			@RequestParam(name = "minTotal", required = false) BigDecimal minTotal,
			@RequestParam(name = "maxTotal", required = false) BigDecimal maxTotal,
			@RequestParam(name = "customerId", required = false) String customerId,
			@RequestParam(name = "q", required = false) String q, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		OrderFilter filter = new OrderFilter(status, paymentStatus, from, to, minTotal, maxTotal, customerId, q, null);
		return ResponseEntity.ok(ApiResponse.success("OK",
				orders.list(storeId, filter, params.toPageable(OrderService.SORT_FIELDS))));
	}

	@GetMapping("/stats")
	public ResponseEntity<ApiResponse<OrderStats>> stats(@PathVariable String storeId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", orders.stats(storeId)));
	}

	@GetMapping("/export")
	public ResponseEntity<byte[]> export(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "paymentStatus", required = false) String paymentStatus,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to,
			@RequestParam(name = "minTotal", required = false) BigDecimal minTotal,
			@RequestParam(name = "maxTotal", required = false) BigDecimal maxTotal,
			@RequestParam(name = "customerId", required = false) String customerId,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "ids", required = false) String ids, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		byte[] csv = orders.exportCsv(storeId,
				new OrderFilter(status, paymentStatus, from, to, minTotal, maxTotal, customerId, q, ids));
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"orders.csv\"").body(csv);
	}

	@GetMapping("/{orderId}")
	public ResponseEntity<ApiResponse<OrderView>> get(@PathVariable String storeId, @PathVariable String orderId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", orders.detail(storeId, orderId)));
	}

	/** L-03: a phone or walk-in order. Same body as T-30; the staff member is the actor. */
	@PostMapping
	public ResponseEntity<ApiResponse<PlacedOrder>> create(@PathVariable String storeId,
			@RequestBody PlaceOrderRequest request,
			@RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreAccess granted = access.require(storeId, user.getId(), StoreRole.MANAGER);
		OrderService.Placed placed = orders.place(granted.store(), request, idempotencyKey, true, user.getId(),
				ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Order created",
				orders.placedView(granted.store(), placed.order())));
	}

	@PatchMapping("/{orderId}/status")
	public ResponseEntity<ApiResponse<OrderView>> status(@PathVariable String storeId, @PathVariable String orderId,
			@RequestBody StatusRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreDocument store = access.require(storeId, user.getId(), StoreRole.SUPPORT).store();
		return ResponseEntity.ok(ApiResponse.success("Status updated", orders.changeStatus(store, user.getId(),
				orderId, request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PatchMapping("/{orderId}")
	public ResponseEntity<ApiResponse<OrderView>> patch(@PathVariable String storeId, @PathVariable String orderId,
			@RequestBody OrderPatchRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("Order updated", orders.patch(storeId, user.getId(), orderId,
				request, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping("/{orderId}/notes")
	public ResponseEntity<ApiResponse<OrderView>> note(@PathVariable String storeId, @PathVariable String orderId,
			@RequestBody NoteRequest request, Authentication authentication) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.SUPPORT);
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(ApiResponse.success("Note added", orders.addNote(storeId, user.getId(), orderId, request)));
	}

	@PostMapping("/{orderId}/refund")
	public ResponseEntity<ApiResponse<OrderView>> refund(@PathVariable String storeId, @PathVariable String orderId,
			@RequestBody RefundRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreDocument store = access.require(storeId, user.getId(), StoreRole.MANAGER).store();
		return ResponseEntity.ok(ApiResponse.success("Refunded", orders.refund(store, user.getId(), orderId, request,
				ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping("/{orderId}/resend-confirmation")
	public ResponseEntity<ApiResponse<Void>> resend(@PathVariable String storeId, @PathVariable String orderId,
			Authentication authentication) {
		StoreDocument store = access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT).store();
		orders.resendConfirmation(store, orderId);
		return ResponseEntity.ok(ApiResponse.success("Confirmation sent", null));
	}

	@PostMapping("/bulk")
	public ResponseEntity<ApiResponse<BulkResult>> bulk(@PathVariable String storeId,
			@RequestBody BulkRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		StoreDocument store = access.require(storeId, user.getId(), StoreRole.MANAGER).store();
		return ResponseEntity.ok(ApiResponse.success("Done", orders.bulk(store, user.getId(), request, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@GetMapping("/{orderId}/invoice")
	public ResponseEntity<byte[]> invoice(@PathVariable String storeId, @PathVariable String orderId,
			@RequestParam(name = "format", defaultValue = "pdf") String format, Authentication authentication) {
		StoreDocument store = access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT).store();
		OrderDocument order = orders.find(storeId, orderId);
		byte[] pdf = InvoicePdf.render(store, order);
		return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
				.header(HttpHeaders.CONTENT_DISPOSITION,
						"inline; filename=\"invoice-" + order.getNumber().substring(1) + ".pdf\"")
				.body(pdf);
	}

	@DeleteMapping("/{orderId}")
	public ResponseEntity<Void> delete(@PathVariable String storeId, @PathVariable String orderId,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.OWNER);
		orders.delete(storeId, user.getId(), orderId, ip(http), http.getHeader(HttpHeaders.USER_AGENT));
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
