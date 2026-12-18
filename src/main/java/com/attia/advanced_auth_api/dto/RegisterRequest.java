package com.attia.advanced_auth_api.dto;

import com.attia.advanced_auth_api.util.PasswordRules;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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
public class RegisterRequest {
	@NotBlank
	@Email
	private String email;

	@NotBlank
	@Pattern(regexp = PasswordRules.PATTERN, message = PasswordRules.MESSAGE)
	private String password;

	@Size(max = 120)
	private String fullName;
}
