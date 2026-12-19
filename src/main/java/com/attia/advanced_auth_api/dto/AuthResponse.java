package com.attia.advanced_auth_api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuthResponse {
	private String accessToken;
	private UserResponse user;
	/** Set (with {@code challengeToken}) instead of tokens when the account has 2FA (A-02). */
	private Boolean twoFactorRequired;
	private String challengeToken;
}
