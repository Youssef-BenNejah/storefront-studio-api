package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.catalog.ArtDescriptor;
import com.attia.advanced_auth_api.catalog.CatalogDtos.VariantDto;
import com.attia.advanced_auth_api.design.DesignConfig;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Response shapes of the public storefront API (BACKEND-API.md section T). */
public final class StorefrontDtos {
	private StorefrontDtos() {
	}

	public record Identity(String name, String slogan, String description, String logoUrl, String logoDataUrl,
			String logoMode, String businessType, String language, String currency, String country,
			Map<String, String> socials, String email, String phone) {
	}

	public record PublicSettings(double taxRate, double shippingFlatRate, double freeShippingOver,
			boolean pickupEnabled, List<String> paymentMethods, String checkoutStyle, String footerText,
			List<String> pages) {
	}

	public record NavCategory(String name, String slug) {
	}

	public record Nav(List<NavCategory> categories) {
	}

	public record DomainView(String name) {
	}

	/** T-01. */
	public record StoreConfig(String id, String slug, Identity identity, DesignConfig design,
			PublicSettings settings, DomainView domain, Nav nav, String version) {
	}

	public record PageView(String id, String title, String body) {
	}

	public record PublicCategory(String id, String slug, String name, String description, ArtDescriptor art,
			String image, long productCount) {
	}

	/**
	 * {@code srcset} is ready for the {@code srcset} attribute (empty for remote photos and generated art);
	 * {@code width} and {@code height} are the photo's, so the page can reserve its space.
	 */
	public record PublicImage(String url, ArtDescriptor art, String alt, Integer width, Integer height,
			String srcset, String placeholder, String dominant) {
	}

	public record CategoryRef(String slug, String name) {
	}

	public record PublicProduct(String id, String slug, String title, String description, BigDecimal price,
			BigDecimal compareAtPrice, int stock, String stockState, String sku, String categoryId,
			CategoryRef category, List<PublicImage> images, List<String> tags, double rating, int reviewCount,
			List<VariantDto> variants, String seoTitle, String seoDescription, Instant createdAt) {
	}

	public record Breadcrumb(String name, String path) {
	}

	/** T-13. */
	public record ProductDetail(PublicProduct product, List<Breadcrumb> breadcrumbs, Map<String, Object> jsonLd) {
	}

	public record CategoryFacet(String slug, int count) {
	}

	public record PriceRange(BigDecimal min, BigDecimal max) {
	}

	public record Facets(List<CategoryFacet> categories, PriceRange priceRange, Map<String, List<String>> options,
			List<String> tags) {
	}

	/** T-12 / T-17. */
	public record ProductPage(List<PublicProduct> items, int page, int pageSize, long total, int totalPages,
			Facets facets) {
	}

	public record PageRef(String id, String title) {
	}

	/** T-16. */
	public record SearchSuggestions(List<PublicProduct> products, List<PublicCategory> categories,
			List<PageRef> pages) {
	}

	/** T-07. */
	public record HomeData(List<PublicProduct> featured, List<PublicProduct> newArrivals,
			List<PublicProduct> bestSellers, List<PublicCategory> categories) {
	}

	/** T-19. */
	public record AvailabilityView(String productId, int stock, String stockState, boolean available,
			int maxQuantity) {
	}

	/** The query of T-12 / T-17. */
	public record CatalogQuery(String category, String q, BigDecimal minPrice, BigDecimal maxPrice, String tag,
			Map<String, String> options, boolean inStock, boolean onSale, Double rating, String sort, int page,
			int pageSize) {
	}
}
