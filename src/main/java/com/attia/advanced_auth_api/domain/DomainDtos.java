package com.attia.advanced_auth_api.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import lombok.Data;

/** Request and response shapes of H-02 … H-11. */
public final class DomainDtos {
	private DomainDtos() {
	}

	@Data
	public static class AvailabilityRequest {
		private String domain;
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Availability(boolean valid, boolean available, String domain, String message, Double price,
			String currency, List<String> suggestions) {
	}

	@Data
	public static class PurchaseRequest {
		private Boolean confirm;
		private String paymentMethod;
	}

	public record Purchase(String orderId, String domain, double amount, String currency, String status,
			boolean simulated, Instant purchasedAt) {
	}

	@Data
	public static class ChangeDomainRequest {
		private String name;
		private String mode;
		private String registrar;
	}

	@Data
	public static class RedirectsRequest {
		private Boolean wwwToApex;
		private Boolean httpToHttps;
	}

	public record Redirects(boolean wwwToApex, boolean httpToHttps) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record DomainStatus(String name, String mode, String registrar, String dnsStatus, String sslStatus,
			List<DomainRecords.Record> records, Instant verifiedAt, Instant sslIssuedAt, Redirects redirects,
			Boolean purchased, Boolean live, String detail, Instant checkedAt, String jobId) {
		public DomainStatus withJob(String id) {
			return new DomainStatus(name, mode, registrar, dnsStatus, sslStatus, records, verifiedAt, sslIssuedAt,
					redirects, purchased, live, detail, checkedAt, id);
		}
	}

	public record Tls(boolean valid, Instant expiresAt, String issuer) {
	}

	public record Http(int status, long ms) {
	}

	public record Health(String dns, Tls tls, Http http, String detail, Instant checkedAt) {
	}

	public record JobRef(String jobId) {
	}
}
