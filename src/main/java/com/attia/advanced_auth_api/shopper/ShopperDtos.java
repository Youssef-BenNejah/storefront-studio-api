package com.attia.advanced_auth_api.shopper;

import com.attia.advanced_auth_api.util.PasswordRules;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** U-01 … U-13 payloads (BACKEND-API.md section 5.U). */
public final class ShopperDtos {
	private ShopperDtos() {
	}

	public record RegisterRequest(@NotBlank @Size(max = 100) String name, @NotBlank @Email @Size(max = 254) String email,
			@NotBlank @Pattern(regexp = PasswordRules.PATTERN, message = PasswordRules.MESSAGE) String password,
			@Size(max = 30) String phone, Boolean marketingOptIn) {
	}

	public record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 200) String password) {
	}

	public record ForgotRequest(@NotBlank @Email @Size(max = 254) String email) {
	}

	public record ResetRequest(@NotBlank @Size(max = 200) String token,
			@NotBlank @Pattern(regexp = PasswordRules.PATTERN, message = PasswordRules.MESSAGE) String newPassword) {
	}

	public record ChangePasswordRequest(@NotBlank @Size(max = 200) String currentPassword,
			@NotBlank @Pattern(regexp = PasswordRules.PATTERN, message = PasswordRules.MESSAGE) String newPassword) {
	}

	public record ProfilePatch(@Size(min = 1, max = 100) String name, @Size(max = 30) String phone,
			Boolean marketingOptIn) {
	}

	public record DeleteRequest(@NotBlank @Size(max = 200) String password) {
	}

	public record AddressRequest(@Size(max = 40) String label, @NotBlank @Size(max = 100) String name,
			@Size(max = 30) String phone, @NotBlank @Size(max = 200) String address,
			@NotBlank @Size(max = 100) String city, @Size(max = 20) String postalCode,
			@Size(max = 60) String country, Boolean makeDefault) {
	}

	public record ShopperView(String id, String email, String name, String phone, boolean marketingOptIn,
			boolean emailVerified, Instant createdAt) {
	}

	public record AuthView(String accessToken, ShopperView shopper) {
	}

	public record AddressView(String id, String label, String name, String phone, String address, String city,
			String postalCode, String country, @JsonProperty("default") boolean defaultAddress) {
	}

	public record OrderRow(String number, String status, String paymentStatus, java.math.BigDecimal total,
			String currency, int items, Instant placedAt) {
	}

	public record ExportView(Instant exportedAt, ShopperView profile, List<AddressView> addresses,
			List<java.util.Map<String, Object>> orders, List<String> wishlist,
			List<java.util.Map<String, Object>> reviews, java.util.Map<String, Object> newsletter) {
	}
}
