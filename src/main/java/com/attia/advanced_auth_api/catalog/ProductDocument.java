package com.attia.advanced_auth_api.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code products}. Endpoints arrive in phase 2; phase 1 only seeds them. */
@Document(collection = "products")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductDocument {
	@Id
	private String id;
	private String storeId;
	private String title;
	private String slug;
	private String description;
	private BigDecimal price;
	private BigDecimal compareAtPrice;
	private int stock;
	private String sku;
	private String categoryId;
	@Builder.Default
	private List<Image> images = new ArrayList<>();
	@Builder.Default
	private List<String> tags = new ArrayList<>();
	private double rating;
	private int reviewCount;
	@Builder.Default
	private List<Variant> variants = new ArrayList<>();
	@Builder.Default
	private String status = "active";
	private String seoTitle;
	private String seoDescription;
	private Integer lowStockThreshold;
	private Instant deletedAt;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Image {
		private String assetId;
		private String url;
		private ArtDescriptor art;
		private String alt;
		private int position;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Variant {
		private String id;
		private String name;
		private List<String> options;
	}
}
