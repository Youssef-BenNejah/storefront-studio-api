package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.store.StoreDocument;
import java.util.List;

/** The two DNS records the owner has to add, shared by H-01, H-04, H-06 and the verifier. */
public final class DomainRecords {
	public static final String PLATFORM_DOMAIN = "storefront-studio.app";
	public static final int TTL = 300;

	public record Record(String type, String host, String value, int ttl, String status) {
	}

	private DomainRecords() {
	}

	public static List<Record> forDomain(StoreDocument.Domain domain, String serverIp) {
		String status = domain == null || domain.getDnsStatus() == null ? "pending" : switch (domain.getDnsStatus()) {
			case "verified" -> "verified";
			case "propagating" -> "propagating";
			default -> "pending";
		};
		return List.of(new Record("A", "@", serverIp, TTL, status), new Record("A", "www", serverIp, TTL, status));
	}
}
