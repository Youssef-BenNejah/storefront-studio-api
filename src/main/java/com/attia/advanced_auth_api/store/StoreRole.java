package com.attia.advanced_auth_api.store;

/** Store-level roles (BACKEND-API.md 2.3). Ordered from least to most privileged. */
public enum StoreRole {
	SUPPORT(1),
	MANAGER(2),
	OWNER(3);

	private final int rank;

	StoreRole(int rank) {
		this.rank = rank;
	}

	public boolean atLeast(StoreRole minimum) {
		return rank >= minimum.rank;
	}
}
