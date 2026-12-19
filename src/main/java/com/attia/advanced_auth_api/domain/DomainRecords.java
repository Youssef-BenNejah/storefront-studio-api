package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.store.StoreDocument;
import java.util.List;

/** The DNS records the owner has to add, shared by H-04, H-06, the verifier and DNS-SETUP.md. */
public final class DomainRecords {
	public static final String APEX_IP = "76.76.21.21";
	public static final String WWW_TARGET = "cname.storefront-studio.app";
	public static final String PLATFORM_DOMAIN = "storefront-studio.app";
	public static final String TXT_HOST = "_storefront-verify";
	public static final int TTL = 300;

	public record Record(String type, String host, String value, int ttl, String status) {
	}

	private DomainRecords() {
	}

	public static List<Record> forDomain(StoreDocument.Domain domain) {
		String status = domain == null || domain.getDnsStatus() == null ? "pending" : switch (domain.getDnsStatus()) {
			case "verified" -> "verified";
			case "propagating" -> "propagating";
			default -> "pending";
		};
		String token = domain == null || domain.getDnsToken() == null ? "" : domain.getDnsToken();
		return List.of(new Record("A", "@", APEX_IP, TTL, status), new Record("CNAME", "www", WWW_TARGET, TTL, status),
				new Record("TXT", TXT_HOST, token, TTL, status));
	}
}
