package com.attia.advanced_auth_api.reference;

import com.attia.advanced_auth_api.catalog.CatalogSeeder;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

/** C-01 … C-12, C-14: public, cacheable reference data (BACKEND-API.md section 5.C). */
@RestController
@RequestMapping("/api/v1/reference")
public class ReferenceController {
	private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofHours(1)).cachePublic();

	private final ReferenceData reference;
	private final CatalogSeeder seeder;
	private final ReferenceOverrides overrides;

	public ReferenceController(ReferenceData reference, CatalogSeeder seeder, ReferenceOverrides overrides) {
		this.reference = reference;
		this.seeder = seeder;
		this.overrides = overrides;
	}

	@GetMapping("/business-types")
	public ResponseEntity<?> businessTypes(WebRequest request) {
		return serve("business-types", request);
	}

	@GetMapping("/palettes")
	public ResponseEntity<?> palettes(WebRequest request) {
		return serve("palettes", request);
	}

	@GetMapping("/font-pairs")
	public ResponseEntity<?> fontPairs(WebRequest request) {
		return serve("font-pairs", request);
	}

	@GetMapping("/style-presets")
	public ResponseEntity<?> stylePresets(WebRequest request) {
		return serve("style-presets", request);
	}

	@GetMapping("/design-options")
	public ResponseEntity<?> designOptions(WebRequest request) {
		return serve("design-options", request);
	}

	@GetMapping("/sections")
	public ResponseEntity<?> sections(WebRequest request) {
		return serve("sections", request);
	}

	@GetMapping("/currencies")
	public ResponseEntity<?> currencies(WebRequest request) {
		return serve("currencies", request);
	}

	@GetMapping("/countries")
	public ResponseEntity<?> countries(WebRequest request) {
		return serve("countries", request);
	}

	@GetMapping("/registrars")
	public ResponseEntity<?> registrars(WebRequest request) {
		return serve("registrars", request);
	}

	@GetMapping("/payment-methods")
	public ResponseEntity<?> paymentMethods(WebRequest request) {
		return serve("payment-methods", request);
	}

	@GetMapping("/static-pages")
	public ResponseEntity<?> staticPages(WebRequest request) {
		return serve("static-pages", request);
	}

	@GetMapping("/blocked-domains")
	public ResponseEntity<?> blockedDomains(WebRequest request) {
		return serve("blocked-domains", request);
	}

	/** C-12: a seeded product / category set for a business type. */
	@GetMapping("/catalog-seed")
	public ResponseEntity<ApiResponse<CatalogSeedResponse>> catalogSeed(
			@RequestParam("type") String type,
			@RequestParam(name = "language", defaultValue = "en") String language,
			@RequestParam(name = "count", defaultValue = "16") int count,
			@RequestParam(name = "seed", defaultValue = "1") long seed) {
		if (!reference.isBusinessType(type)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Unknown business type: " + type);
		}
		if (!ReferenceData.LANGUAGES.contains(language)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Unknown language: " + language);
		}
		if (!List.of(0, 8, 16, 24).contains(count)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "count must be 0, 8, 16 or 24");
		}
		CatalogSeeder.Generated generated = seeder.generate(type, language, seed, count,
				CatalogSeeder.DEFAULT_COLORS);
		List<SeedCategory> categories = generated.categories().stream().map(c -> new SeedCategory(
				"cat-" + (c.getPosition() + 1), c.getSlug(), c.getName(), c.getDescription(), c.getArt())).toList();
		List<SeedProduct> products = new java.util.ArrayList<>();
		for (int i = 0; i < generated.products().size(); i++) {
			var p = generated.products().get(i);
			products.add(new SeedProduct("prod-" + (i + 1), p.getSlug(), p.getTitle(), p.getDescription(),
					p.getPrice(), p.getCompareAtPrice(), p.getStock(), p.getSku(),
					"cat-" + (generated.productCategoryIndex().get(i) + 1), p.getImages(), p.getTags(),
					p.getRating(), p.getReviewCount(), p.getVariants(), p.getStatus(), p.getSeoTitle(),
					p.getSeoDescription()));
		}
		ResponseEntity.BodyBuilder response = ResponseEntity.ok().cacheControl(CACHE);
		return response.body(ApiResponse.success("OK", new CatalogSeedResponse(categories, products)));
	}

	private ResponseEntity<?> serve(String name, WebRequest request) {
		String etag = overrides.etag(name);
		if (request.checkNotModified(etag)) {
			return null;
		}
		JsonNode data = overrides.document(name);
		return ResponseEntity.ok().cacheControl(CACHE).eTag(etag).body(ApiResponse.success("OK", data));
	}

	public record SeedCategory(String id, String slug, String name, String description,
			com.attia.advanced_auth_api.catalog.ArtDescriptor art) {
	}

	public record SeedProduct(String id, String slug, String title, String description, java.math.BigDecimal price,
			java.math.BigDecimal compareAtPrice, int stock, String sku, String categoryId,
			List<com.attia.advanced_auth_api.catalog.ProductDocument.Image> images, List<String> tags,
			double rating, int reviewCount, List<com.attia.advanced_auth_api.catalog.ProductDocument.Variant> variants,
			String status, String seoTitle, String seoDescription) {
	}

	public record CatalogSeedResponse(List<SeedCategory> categories, List<SeedProduct> products) {
	}
}
