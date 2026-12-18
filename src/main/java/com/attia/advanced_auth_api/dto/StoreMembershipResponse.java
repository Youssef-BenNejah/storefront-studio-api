package com.attia.advanced_auth_api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A store the account belongs to. Always empty until stores exist (phase 1). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoreMembershipResponse {
	private String storeId;
	private String name;
	private String role;
}
