package com.attia.advanced_auth_api.draft;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** D-01 … D-03 (BACKEND-API.md section 5.D). */
@RestController
@RequestMapping("/api/v1/drafts/current")
public class WizardDraftController {
	private final WizardDraftService service;

	public WizardDraftController(WizardDraftService service) {
		this.service = service;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<Map<String, Object>>> get(Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK", service.current(user.getId())));
	}

	/** D-04 */
	@GetMapping("/history")
	public ResponseEntity<ApiResponse<java.util.List<WizardDraftService.HistoryEntry>>> history(
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("OK", service.history(user.getId())));
	}

	@org.springframework.web.bind.annotation.PostMapping("/history/{snapshotId}/restore")
	public ResponseEntity<ApiResponse<Map<String, Object>>> restore(
			@org.springframework.web.bind.annotation.PathVariable String snapshotId,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		return ResponseEntity.ok(ApiResponse.success("Restored", service.restore(user.getId(), snapshotId)));
	}

	@PutMapping
	public ResponseEntity<Void> put(@RequestBody Map<String, Object> body, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		service.save(user.getId(), body);
		return ResponseEntity.noContent().build();
	}

	@DeleteMapping
	public ResponseEntity<Void> delete(Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		service.discard(user.getId());
		return ResponseEntity.noContent().build();
	}
}
