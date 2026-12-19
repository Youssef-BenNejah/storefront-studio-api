package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.export.ExportDtos.ExportRequest;
import com.attia.advanced_auth_api.export.ExportDtos.ExportStarted;
import com.attia.advanced_auth_api.export.ExportDtos.ExportView;
import com.attia.advanced_auth_api.export.ExportDtos.Revealed;
import com.attia.advanced_auth_api.export.ExportDtos.Sent;
import com.attia.advanced_auth_api.export.ExportDtos.ShareLink;
import com.attia.advanced_auth_api.export.ExportDtos.SuccessView;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** I-01 … I-11 (BACKEND-API.md section 5.I). */
@RestController
@RequestMapping("/api/v1/stores/{storeId}")
public class ExportController {
	private final SuccessService success;
	private final ExportService exports;

	public ExportController(SuccessService success, ExportService exports) {
		this.success = success;
		this.exports = exports;
	}

	@GetMapping("/success")
	public ResponseEntity<ApiResponse<SuccessView>> success(@PathVariable String storeId,
			Authentication authentication) {
		return ok(success.success(storeId, user(authentication)));
	}

	@PostMapping("/credentials/reveal")
	public ResponseEntity<ApiResponse<Revealed>> reveal(@PathVariable String storeId, Authentication authentication,
			HttpServletRequest http) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success("OK",
				success.reveal(storeId, user(authentication), ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping("/credentials/acknowledge")
	public ResponseEntity<Void> acknowledge(@PathVariable String storeId, Authentication authentication) {
		success.acknowledge(storeId, user(authentication));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/credentials/email")
	public ResponseEntity<ApiResponse<Sent>> email(@PathVariable String storeId, Authentication authentication) {
		return ok(success.sendAccessMail(storeId, user(authentication)));
	}

	@GetMapping("/export/config")
	public ResponseEntity<ObjectNode> config(@PathVariable String storeId,
			@RequestParam(name = "includeOrders", defaultValue = "false") boolean includeOrders,
			Authentication authentication) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
				.body(exports.config(storeId, user(authentication), includeOrders));
	}

	@PostMapping("/export")
	public ResponseEntity<ApiResponse<ExportStarted>> start(@PathVariable String storeId,
			@RequestBody(required = false) ExportRequest request, Authentication authentication,
			HttpServletRequest http) {
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success("Export started",
				exports.start(storeId, user(authentication), request, ip(http),
						http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@GetMapping("/export/files/dns-setup")
	public ResponseEntity<byte[]> dnsSetup(@PathVariable String storeId, Authentication authentication) {
		return ResponseEntity.ok().contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("DNS-SETUP.md")
						.build().toString())
				.body(exports.dnsSetup(storeId, user(authentication)).getBytes(StandardCharsets.UTF_8));
	}

	@GetMapping("/export/{exportId}")
	public ResponseEntity<ApiResponse<ExportView>> status(@PathVariable String storeId,
			@PathVariable String exportId, Authentication authentication) {
		return ok(exports.status(storeId, exportId, user(authentication)));
	}

	@GetMapping("/export/{exportId}/download")
	public ResponseEntity<byte[]> download(@PathVariable String storeId, @PathVariable String exportId,
			@RequestParam(name = "token", required = false) String token, Authentication authentication) {
		ExportService.Download file = exports.download(storeId, exportId, user(authentication), token);
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
				.cacheControl(CacheControl.noStore())
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.fileName())
						.build().toString())
				.body(file.bytes());
	}

	/** I-10: public (no sign-in) while the store is live. */
	@GetMapping("/qr")
	public ResponseEntity<byte[]> qr(@PathVariable String storeId,
			@RequestParam(name = "format", defaultValue = "svg") String format,
			@RequestParam(name = "size", defaultValue = "256") int size) {
		if ("png".equalsIgnoreCase(format)) {
			return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
					.cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic())
					.body(success.qrPng(storeId, size));
		}
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/svg+xml"))
				.cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic())
				.body(success.qrSvg(storeId).getBytes(StandardCharsets.UTF_8));
	}

	@GetMapping("/share-link")
	public ResponseEntity<ApiResponse<ShareLink>> shareLink(@PathVariable String storeId,
			Authentication authentication) {
		return ok(success.shareLink(storeId, user(authentication)));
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
