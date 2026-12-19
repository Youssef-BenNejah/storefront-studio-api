package com.attia.advanced_auth_api.domain;

/** Demo / dev: every domain is "verified" at once, so provisioning can be shown without owning a domain. */
public class DemoDnsVerifier implements DnsVerifier {
	@Override
	public Result check(String domain, String dnsToken) {
		return new Result(Status.VERIFIED, "A " + domain + " -> " + DomainRecords.APEX_IP + " (demo)");
	}
}
