package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.domain.DomainDtos.Availability;
import com.attia.advanced_auth_api.domain.DomainDtos.AvailabilityRequest;
import com.attia.advanced_auth_api.domain.DomainDtos.ChangeDomainRequest;
import com.attia.advanced_auth_api.domain.DomainDtos.DomainStatus;
import com.attia.advanced_auth_api.domain.DomainDtos.Health;
import com.attia.advanced_auth_api.domain.DomainDtos.JobRef;
import com.attia.advanced_auth_api.domain.DomainDtos.Purchase;
import com.attia.advanced_auth_api.domain.DomainDtos.PurchaseRequest;
import com.attia.advanced_auth_api.domain.DomainDtos.Redirects;
import com.attia.advanced_auth_api.domain.DomainDtos.RedirectsRequest;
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
import org.springframework.web.bind.annotation.RestController;

/** H-02 … H-11 (BACKEND-API.md section 5.H). H-01 lives in {@code store.DomainController}. */
@RestController
@RequestMapping("/api/v1")
public class DomainAdminController {
	private final DomainService domains;

	public DomainAdminController(DomainService domains) {
		this.domains = domains;
	}

	@PostMapping("/domains/availability")
	public ResponseEntity<ApiResponse<Availability>> availability(@RequestBody AvailabilityRequest request) {
		return ok(domains.availability(request == null ? null : request.getDomain()));
	}

	@PostMapping("/stores/{storeId}/domain/purchase")
	public ResponseEntity<ApiResponse<Purchase>> purchase(@PathVariable String storeId,
			@RequestBody(required = false) PurchaseRequest request, Authentication authentication,
			HttpServletRequest http) {
		boolean confirm = request != null && Boolean.TRUE.equals(request.getConfirm());
		return ok(domains.purchase(storeId, user(authentication), confirm, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT)));
	}

	@GetMapping("/stores/{storeId}/domain")
	public ResponseEntity<ApiResponse<DomainStatus>> get(@PathVariable String storeId,
			Authentication authentication) {
		return ok(domains.status(storeId, user(authentication), StoreRole.SUPPORT));
	}

	@PutMapping("/stores/{storeId}/domain")
	public ResponseEntity<ApiResponse<DomainStatus>> change(@PathVariable String storeId,
			@RequestBody ChangeDomainRequest request, Authentication authentication, HttpServletRequest http) {
		return ok(domains.change(storeId, user(authentication), request, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT)));
	}

	@GetMapping("/stores/{storeId}/domain/records")
	public ResponseEntity<ApiResponse<List<DomainRecords.Record>>> records(@PathVariable String storeId,
			Authentication authentication) {
		return ok(domains.records(storeId, user(authentication)));
	}

	@PostMapping("/stores/{storeId}/domain/verify")
	public ResponseEntity<ApiResponse<JobRef>> verify(@PathVariable String storeId, Authentication authentication) {
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success("Verification started",
				new JobRef(domains.verify(storeId, user(authentication)).getId())));
	}

	@PostMapping("/stores/{storeId}/domain/ssl")
	public ResponseEntity<ApiResponse<JobRef>> ssl(@PathVariable String storeId, Authentication authentication) {
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success("Certificate requested",
				new JobRef(domains.requestSsl(storeId, user(authentication)).getId())));
	}

	@DeleteMapping("/stores/{storeId}/domain")
	public ResponseEntity<ApiResponse<DomainStatus>> detach(@PathVariable String storeId,
			Authentication authentication, HttpServletRequest http) {
		return ok(domains.detach(storeId, user(authentication), ip(http), http.getHeader(HttpHeaders.USER_AGENT)));
	}

	@PatchMapping("/stores/{storeId}/domain/redirects")
	public ResponseEntity<ApiResponse<Redirects>> redirects(@PathVariable String storeId,
			@RequestBody RedirectsRequest request, Authentication authentication) {
		return ok(domains.redirects(storeId, user(authentication), request));
	}

	@GetMapping("/stores/{storeId}/domain/health")
	public ResponseEntity<ApiResponse<Health>> health(@PathVariable String storeId, Authentication authentication) {
		return ok(domains.health(storeId, user(authentication)));
	}

	private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
		return ResponseEntity.ok(ApiResponse.success("OK", body));
	}

	static String user(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
