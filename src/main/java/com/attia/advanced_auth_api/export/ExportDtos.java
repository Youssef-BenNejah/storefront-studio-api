package com.attia.advanced_auth_api.export;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import lombok.Data;

/** Request and response shapes of I-01 … I-11. */
public final class ExportDtos {
	private ExportDtos() {
	}

	@Data
	public static class ExportRequest {
		private Boolean includeAdmin;
		private Boolean includeCredentials;
		private Boolean includeOrders;
	}

	public record ExportStarted(String exportId, String jobId) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ExportView(String exportId, String jobId, String state, long bytes, List<String> files,
			boolean standalone, String fileName, String downloadUrl, Instant expiresAt, String error) {
	}

	public record Qr(String svg, String pngUrl) {
	}

	public record CredentialsInfo(boolean available, String email, boolean acknowledged) {
	}

	public record SuccessView(String storeUrl, String adminUrl, String status, Qr qr,
			com.attia.advanced_auth_api.domain.DomainDtos.DomainStatus domain, List<String> nextSteps,
			CredentialsInfo credentials) {
	}

	public record Revealed(String email, String temporaryPassword) {
	}

	public record Sent(List<String> sentTo) {
	}

	public record ShareLink(String url, String shortUrl, String title, String description, String ogImage) {
	}
}
