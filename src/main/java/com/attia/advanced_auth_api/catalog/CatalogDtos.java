package com.attia.advanced_auth_api.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** Request and response shapes of the M-* (products) and N-* (categories) endpoints. */
public final class CatalogDtos {
	private CatalogDtos() {
	}

	/** Mutable on purpose: PATCH merges the sent fields into it with Jackson's {@code readerForUpdating}. */
	@Data
	public static class ProductRequest {
		private String title;
		private String slug;
		private String description;
		private BigDecimal price;
		private BigDecimal compareAtPrice;
		private Integer stock;
		private String sku;
		private String categoryId;
		private List<ImageDto> images = new ArrayList<>();
		private List<String> tags = new ArrayList<>();
		private List<VariantDto> variants = new ArrayList<>();
		private String status;
		private String seoTitle;
		private String seoDescription;
		private Integer lowStockThreshold;
	}

	@Data
	public static class ImageDto {
		private String assetId;
		private String url;
		private ArtDescriptor art;
		private String alt;
		private Integer position;
	}

	@Data
	public static class VariantDto {
		private String id;
		private String name;
		private List<String> options = new ArrayList<>();
	}

	public record ProductView(String id, String storeId, String slug, String title, String description,
			BigDecimal price, BigDecimal compareAtPrice, int stock, String sku, String categoryId,
			List<ImageView> images, List<String> tags, double rating, int reviewCount, List<VariantDto> variants,
			String status, String seoTitle, String seoDescription, Integer lowStockThreshold, Instant createdAt,
			Instant updatedAt) {
	}

	public record ImageView(String assetId, String url, ArtDescriptor art, String alt, int position) {
	}

	/** {@code { delta }} or {@code { set }}, never both. */
	@Data
	public static class StockRequest {
		private Integer delta;
		private Integer set;
		private String reason;
	}

	public record StockResult(String productId, int before, int after, int delta) {
	}

	public record StockMovementView(String id, int before, int after, int delta, String reason, String actorId,
			Instant at) {
	}

	@Data
	public static class BulkRequest {
		private List<String> ids = new ArrayList<>();
		private String action;
		private JsonNode payload;
	}

	public record BulkFailure(String id, String code, String message) {
	}

	/** Partial success is normal: every id lands in exactly one of the two lists. */
	public record BulkResult(String action, List<String> succeeded, List<BulkFailure> failed) {
	}

	public record Availability(boolean available, String value) {
	}

	/** Query filters of M-01 / M-10. */
	public record ProductFilter(String status, String categoryId, String q, String stock, BigDecimal minPrice,
			BigDecimal maxPrice, String tag) {
	}

	@Data
	public static class CategoryRequest {
		private String name;
		private String slug;
		private String description;
		private String imageAssetId;
		private ArtDescriptor art;
		private Boolean visible;
	}

	public record CategoryView(String id, String name, String slug, String description, ArtDescriptor art,
			String imageAssetId, String imageUrl, int position, boolean visible, long productCount,
			Instant createdAt, Instant updatedAt) {
	}

	@Data
	public static class CategoryOrderRequest {
		private List<String> ids = new ArrayList<>();
	}
}
