package com.attia.advanced_auth_api.util;

import com.attia.advanced_auth_api.document.Role;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Builder
public class AuthenticatedUser {
	private final String id;
	private final String email;
	private final Role role;
	/** V-06: the platform admin behind an impersonation token, {@code null} for a normal sign-in. */
	private final String impersonatedBy;
	/** V-06: the only store an impersonation token may touch. */
	private final String impersonatedStoreId;

	public boolean isImpersonation() {
		return impersonatedBy != null;
	}
}
