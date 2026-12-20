package com.attia.advanced_auth_api.media;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md {@code media_assets}: metadata of one stored image (its files live in {@link MediaStorage}). */
@Document(collection = "media_assets")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MediaAssetDocument {
	@Id
	private String id;
	private String storeId;
	private String kind;
	private String name;
	private String mime;
	private long bytes;
	private int width;
	private int height;
	private String sha256;
	private String alt;
	/** Relative path of each size, e.g. {@code /media/<storeId>/<id>/md.jpg}. */
	private String url;
	private String sm;
	private String md;
	private String lg;
	/** Every width a srcset can use, smallest first (empty for assets stored before B3: see the backfill). */
	private java.util.List<Variant> variants;
	/** A tiny blurred JPEG data URL and the average colour, for the loading state. */
	private String placeholder;
	private String dominant;
	private String createdBy;
	@CreatedDate
	private Instant createdAt;

	@Getter
	@Setter
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Variant {
		private int w;
		private int h;
		/** Relative path, e.g. {@code /media/<storeId>/<id>/w640.jpg}. */
		private String url;
		private long bytes;
	}
}
