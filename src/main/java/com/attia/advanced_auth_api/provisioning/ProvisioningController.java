package com.attia.advanced_auth_api.provisioning;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.JobView;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.OptionsRequest;
import com.attia.advanced_auth_api.provisioning.ProvisioningDtos.ProvisioningView;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** G-01 … G-07 (BACKEND-API.md section 5.G). */
@RestController
@RequestMapping("/api/v1")
public class ProvisioningController {
	private final ProvisioningService provisioning;

	public ProvisioningController(ProvisioningService provisioning) {
		this.provisioning = provisioning;
	}

	@GetMapping("/stores/{storeId}/provisioning")
	public ResponseEntity<ApiResponse<ProvisioningView>> get(@PathVariable String storeId,
			Authentication authentication) {
		return ok(provisioning.view(storeId, user(authentication)));
	}

	/** SSE. EventSource cannot send a bearer token, so clients use fetch streaming (like S-04). */
	@GetMapping(path = "/stores/{storeId}/provisioning/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public ResponseEntity<SseEmitter> stream(@PathVariable String storeId,
			@RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
			@RequestParam(name = "lastEventId", required = false) String lastEventIdParam,
			Authentication authentication) {
		long last = parseId(lastEventId != null ? lastEventId : lastEventIdParam);
		return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
				.header("X-Accel-Buffering", "no").body(provisioning.stream(storeId, user(authentication), last));
	}

	@PostMapping("/stores/{storeId}/provisioning/skip-wait")
	public ResponseEntity<ApiResponse<ProvisioningView>> skipWait(@PathVariable String storeId,
			Authentication authentication) {
		return ok(provisioning.skipWait(storeId, user(authentication)));
	}

	@PostMapping("/stores/{storeId}/provisioning/options")
	public ResponseEntity<ApiResponse<ProvisioningView>> options(@PathVariable String storeId,
			@RequestBody OptionsRequest request, Authentication authentication) {
		return ok(provisioning.options(storeId, user(authentication), request.getSimulateDnsDelay()));
	}

	@PostMapping("/stores/{storeId}/provisioning/retry")
	public ResponseEntity<ApiResponse<ProvisioningView>> retry(@PathVariable String storeId,
			Authentication authentication, HttpServletRequest http) {
		return ok(provisioning.retry(storeId, user(authentication), ip(http), http.getHeader(HttpHeaders.USER_AGENT)));
	}

	@PostMapping("/stores/{storeId}/provisioning/cancel")
	public ResponseEntity<ApiResponse<ProvisioningView>> cancel(@PathVariable String storeId,
			Authentication authentication, HttpServletRequest http) {
		return ok(provisioning.cancel(storeId, user(authentication), ip(http),
				http.getHeader(HttpHeaders.USER_AGENT)));
	}

	@GetMapping("/jobs/{jobId}")
	public ResponseEntity<ApiResponse<JobView>> job(@PathVariable String jobId, Authentication authentication) {
		return ok(provisioning.job(jobId, user(authentication)));
	}

	private static long parseId(String value) {
		try {
			return value == null ? 0 : Math.max(0, Long.parseLong(value.trim()));
		} catch (NumberFormatException ex) {
			return 0;
		}
	}

	private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
		return ResponseEntity.ok(ApiResponse.success("OK", body));
	}

	private static String user(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
