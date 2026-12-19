package com.attia.advanced_auth_api.admin;

import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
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

/** V-01 … V-12. {@code SecurityConfig} requires ROLE_ADMIN for the whole prefix; an impersonation token never gets here. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
	public record SuspendRequest(String reason) {
	}

	public record OverrideRequest(Map<String, Object> value, Boolean removed) {
	}

	public record FlagRequest(Boolean enabled) {
	}

	private final AdminService admin;

	public AdminController(AdminService admin) {
		this.admin = admin;
	}

	private static String me(Authentication a) {
		return ((AuthenticatedUser) a.getPrincipal()).getId();
	}

	private static String ip(HttpServletRequest r) {
		return AdminAuditFilter.clientIp(r);
	}

	private static String ua(HttpServletRequest r) {
		return r.getHeader("User-Agent");
	}

	private static <T> ResponseEntity<ApiResponse<T>> ok(T data) {
		return ResponseEntity.ok(ApiResponse.success("OK", data));
	}

	@GetMapping("/users")
	public ResponseEntity<?> users(@RequestParam(required = false) String q, @RequestParam(required = false) Role role,
			@RequestParam(required = false) Boolean enabled, PageRequestParams paging) {
		return ok(admin.users(q, role, enabled, paging));
	}

	@GetMapping("/users/{id}")
	public ResponseEntity<?> user(@PathVariable String id) {
		return ok(admin.user(id));
	}

	@PatchMapping("/users/{id}")
	public ResponseEntity<?> patchUser(@PathVariable String id, @RequestBody AdminService.UserPatch patch,
			Authentication auth, HttpServletRequest request) {
		return ok(admin.patchUser(me(auth), id, patch, ip(request), ua(request)));
	}

	@GetMapping("/stores")
	public ResponseEntity<?> stores(@RequestParam(required = false) String q,
			@RequestParam(required = false) String status, PageRequestParams paging) {
		return ok(admin.stores(q, status, paging));
	}

	@GetMapping("/stores/{id}")
	public ResponseEntity<?> store(@PathVariable String id) {
		return ok(admin.store(id));
	}

	@PostMapping("/stores/{id}/suspend")
	public ResponseEntity<?> suspend(@PathVariable String id, @RequestBody(required = false) SuspendRequest body,
			Authentication auth, HttpServletRequest request) {
		return ok(admin.suspend(me(auth), id, body == null ? null : body.reason(), ip(request), ua(request)));
	}

	@PostMapping("/stores/{id}/unsuspend")
	public ResponseEntity<?> unsuspend(@PathVariable String id, Authentication auth, HttpServletRequest request) {
		return ok(admin.unsuspend(me(auth), id, ip(request), ua(request)));
	}

	@PostMapping("/stores/{id}/impersonate")
	public ResponseEntity<?> impersonate(@PathVariable String id, Authentication auth, HttpServletRequest request) {
		return ok(admin.impersonate(me(auth), id, ip(request), ua(request)));
	}

	@GetMapping("/metrics")
	public ResponseEntity<?> metrics() {
		return ok(admin.metrics());
	}

	@GetMapping("/jobs")
	public ResponseEntity<?> jobs(@RequestParam(required = false) String state,
			@RequestParam(required = false) String type, PageRequestParams paging) {
		return ok(admin.jobs(state, type, paging));
	}

	@PostMapping("/jobs/{id}/retry")
	public ResponseEntity<?> retry(@PathVariable String id, Authentication auth, HttpServletRequest request) {
		return ok(admin.retryJob(me(auth), id, ip(request), ua(request)));
	}

	@GetMapping("/audit-log")
	public ResponseEntity<?> audit(@RequestParam(required = false) String actor,
			@RequestParam(required = false) String action, @RequestParam(required = false) String storeId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
			PageRequestParams paging) {
		return ok(admin.audit(actor, action, storeId, from, to, paging));
	}

	@GetMapping("/reference-overrides")
	public ResponseEntity<?> overrides() {
		return ok(admin.overrides());
	}

	@PutMapping("/reference/{list}/{itemId}")
	public ResponseEntity<?> setOverride(@PathVariable String list, @PathVariable String itemId,
			@RequestBody OverrideRequest body, Authentication auth, HttpServletRequest request) {
		return ok(admin.setOverride(me(auth), list, itemId, body.value(), Boolean.TRUE.equals(body.removed()),
				ip(request), ua(request)));
	}

	@DeleteMapping("/reference/{list}/{itemId}")
	public ResponseEntity<?> clearOverride(@PathVariable String list, @PathVariable String itemId,
			Authentication auth, HttpServletRequest request) {
		admin.clearOverride(me(auth), list, itemId, ip(request), ua(request));
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/domains")
	public ResponseEntity<?> domains(@RequestParam(required = false) String q, PageRequestParams paging) {
		return ok(admin.domains(q, paging));
	}

	@GetMapping("/feature-flags")
	public ResponseEntity<?> flags() {
		return ok(admin.flags());
	}

	@PatchMapping("/feature-flags/{name}")
	public ResponseEntity<?> setFlag(@PathVariable String name, @RequestBody FlagRequest body, Authentication auth,
			HttpServletRequest request) {
		return ok(admin.setFlag(me(auth), name, Boolean.TRUE.equals(body.enabled()), ip(request), ua(request)));
	}
}
