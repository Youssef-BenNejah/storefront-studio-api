package com.attia.advanced_auth_api.media;

import java.time.Instant;
import lombok.Data;

public final class MediaDtos {
	private MediaDtos() {
	}

	public record Variants(String sm, String md, String lg) {
	}

	public record MediaView(String id, String storeId, String kind, String name, String url, int width, int height,
			long bytes, String mime, Variants variants, String alt, Instant createdAt) {
	}

	@Data
	public static class FromUrlRequest {
		private String storeId;
		private String url;
		private String kind;
		private String alt;
	}

	@Data
	public static class PatchRequest {
		private String alt;
	}
}
