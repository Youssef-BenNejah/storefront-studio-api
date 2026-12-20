package com.attia.advanced_auth_api.team;

import com.attia.advanced_auth_api.dto.ChangePasswordRequest;
import com.attia.advanced_auth_api.service.PasswordService;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R-22: the A-08 password change under a store-scoped url (any member of the store). */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/security")
public class SecurityPasswordController {
	private final PasswordService passwords;
	private final StoreAccessService access;

	public SecurityPasswordController(PasswordService passwords, StoreAccessService access) {
		this.passwords = passwords;
		this.access = access;
	}

	@PostMapping("/change-password")
	public ResponseEntity<Void> changePassword(@PathVariable String storeId,
			@Valid @RequestBody ChangePasswordRequest request,
			@CookieValue(name = "refresh_token", required = false) String refreshToken,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		access.require(storeId, user.getId(), StoreRole.SUPPORT);
		String forwarded = http.getHeader("X-Forwarded-For");
		String ip = forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : http.getRemoteAddr();
		passwords.changePassword(user.getId(), request.getCurrentPassword(), request.getNewPassword(), refreshToken,
				ip, http.getHeader("User-Agent"));
		return ResponseEntity.noContent().build();
	}
}
