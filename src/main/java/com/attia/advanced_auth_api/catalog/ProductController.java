package com.attia.advanced_auth_api.catalog;

import com.attia.advanced_auth_api.catalog.CatalogDtos.Availability;
import com.attia.advanced_auth_api.catalog.CatalogDtos.BulkRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.BulkResult;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ImageDto;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductFilter;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductView;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockMovementView;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockResult;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** M-01 … M-16, M-10 (BACKEND-API.md section 5.M). Reads need SUPPORT, writes MANAGER, stock SUPPORT. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/products")
public class ProductController {
	private final ProductService products;
	private final CategoryRepository categories;
	private final StoreAccessService access;

	public ProductController(ProductService products, CategoryRepository categories, StoreAccessService access) {
		this.products = products;
		this.categories = categories;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<PageResponse<ProductView>>> list(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "categoryId", required = false) String categoryId,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "stock", required = false) String stock,
			@RequestParam(name = "minPrice", required = false) BigDecimal minPrice,
			@RequestParam(name = "maxPrice", required = false) BigDecimal maxPrice,
			@RequestParam(name = "tag", required = false) String tag, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		ProductFilter filter = new ProductFilter(status, categoryId, q, stock, minPrice, maxPrice, tag);
		return ResponseEntity.ok(ApiResponse.success("OK",
				PageResponse.of(products.list(storeId, filter, params.toPageable(ProductService.SORT_FIELDS)))));
	}

	@GetMapping("/export")
	public ResponseEntity<byte[]> export(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "categoryId", required = false) String categoryId,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "stock", required = false) String stock,
			@RequestParam(name = "minPrice", required = false) BigDecimal minPrice,
			@RequestParam(name = "maxPrice", required = false) BigDecimal maxPrice,
			@RequestParam(name = "tag", required = false) String tag,
			@RequestParam(name = "format", defaultValue = "csv") String format, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		List<ProductDocument> rows = products.listAll(storeId,
				new ProductFilter(status, categoryId, q, stock, minPrice, maxPrice, tag), 10_000);
		Map<String, String> names = new HashMap<>();
		categories.findByStoreIdOrderByPositionAsc(storeId).forEach(c -> names.put(c.getId(), c.getName()));
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"products.csv\"")
				.body(ProductCsv.write(rows, names));
	}

	@GetMapping("/tags")
	public ResponseEntity<ApiResponse<List<String>>> tags(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", products.tags(storeId)));
	}

	@GetMapping("/slug-available")
	public ResponseEntity<ApiResponse<Availability>> slugAvailable(@PathVariable String storeId,
			@RequestParam("slug") String slug, @RequestParam(name = "excludeId", required = false) String excludeId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", products.slugAvailable(storeId, slug, excludeId)));
	}

	@GetMapping("/sku-available")
	public ResponseEntity<ApiResponse<Availability>> skuAvailable(@PathVariable String storeId,
			@RequestParam("sku") String sku, @RequestParam(name = "excludeId", required = false) String excludeId,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", products.skuAvailable(storeId, sku, excludeId)));
	}

	@GetMapping("/{productId}")
	public ResponseEntity<ApiResponse<ProductView>> get(@PathVariable String storeId,
			@PathVariable String productId, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return etag(products.get(storeId, productId), "OK", HttpStatus.OK);
	}

	@PostMapping
	public ResponseEntity<ApiResponse<ProductView>> create(@PathVariable String storeId,
			@RequestBody ProductRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return etag(products.create(storeId, user.getId(), request, ip(http), agent(http)), "Product created",
				HttpStatus.CREATED);
	}

	@PutMapping("/{productId}")
	public ResponseEntity<ApiResponse<ProductView>> replace(@PathVariable String storeId,
			@PathVariable String productId, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@RequestBody ProductRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return etag(products.replace(storeId, user.getId(), productId, request, ifMatch, ip(http), agent(http)),
				"Product updated", HttpStatus.OK);
	}

	@PatchMapping("/{productId}")
	public ResponseEntity<ApiResponse<ProductView>> patch(@PathVariable String storeId,
			@PathVariable String productId, @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
			@RequestBody JsonNode patch, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return etag(products.patch(storeId, user.getId(), productId, patch, ifMatch, ip(http), agent(http)),
				"Product updated", HttpStatus.OK);
	}

	@DeleteMapping("/{productId}")
	public ResponseEntity<Void> delete(@PathVariable String storeId, @PathVariable String productId,
			@RequestParam(name = "hard", defaultValue = "false") boolean hard, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		products.delete(storeId, user.getId(), productId, hard, ip(http), agent(http));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/{productId}/duplicate")
	public ResponseEntity<ApiResponse<ProductView>> duplicate(@PathVariable String storeId,
			@PathVariable String productId, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return etag(products.duplicate(storeId, user.getId(), productId, ip(http), agent(http)),
				"Product duplicated", HttpStatus.CREATED);
	}

	@PatchMapping("/{productId}/stock")
	public ResponseEntity<ApiResponse<StockResult>> stock(@PathVariable String storeId,
			@PathVariable String productId, @RequestBody StockRequest request, Authentication authentication) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("Stock updated",
				products.adjustStock(storeId, user.getId(), productId, request)));
	}

	@GetMapping("/{productId}/stock-history")
	public ResponseEntity<ApiResponse<PageResponse<StockMovementView>>> stockHistory(@PathVariable String storeId,
			@PathVariable String productId, PageRequestParams params, Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK",
				PageResponse.of(products.stockHistory(storeId, productId, params.toPageable()))));
	}

	@PutMapping("/{productId}/images")
	public ResponseEntity<ApiResponse<ProductView>> images(@PathVariable String storeId,
			@PathVariable String productId, @RequestBody List<ImageDto> images, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		return etag(products.replaceImages(storeId, user.getId(), productId, images, ip(http), agent(http)),
				"Gallery updated", HttpStatus.OK);
	}

	public record ImportResult(int rows, int created, boolean dryRun, List<Map<String, Object>> errors) {
	}

	/** M-11: CSV import (same columns as the export). {@code dryRun=true} only checks the rows. */
	@PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ApiResponse<ImportResult>> importCsv(@PathVariable String storeId,
			@org.springframework.web.bind.annotation.RequestPart("file") org.springframework.web.multipart.MultipartFile file,
			@RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun, Authentication authentication,
			HttpServletRequest http) throws java.io.IOException {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		if (file.isEmpty() || file.getSize() > 2_000_000) {
			throw new com.attia.advanced_auth_api.exception.ApiException(HttpStatus.BAD_REQUEST,
					com.attia.advanced_auth_api.exception.ErrorCode.VALIDATION_FAILED,
					"file: send a CSV of at most 2 MB");
		}
		List<Map<String, String>> rows = ProductCsv.parse(new String(file.getBytes(),
				java.nio.charset.StandardCharsets.UTF_8));
		if (rows.size() > 500) {
			throw new com.attia.advanced_auth_api.exception.ApiException(HttpStatus.BAD_REQUEST,
					com.attia.advanced_auth_api.exception.ErrorCode.VALIDATION_FAILED, "file: at most 500 rows");
		}
		Map<String, String> byName = new HashMap<>();
		categories.findByStoreIdOrderByPositionAsc(storeId).forEach(c -> byName.put(c.getName().toLowerCase(
				java.util.Locale.ROOT), c.getId()));
		List<Map<String, Object>> errors = new java.util.ArrayList<>();
		java.util.Set<String> seenSkus = new java.util.HashSet<>();
		java.util.Set<String> seenSlugs = new java.util.HashSet<>();
		int created = 0;
		int line = 1;
		for (Map<String, String> row : rows) {
			line++;
			try {
				ProductRequest r = new ProductRequest();
				r.setTitle(row.getOrDefault("title", ""));
				String slug = row.getOrDefault("slug", "");
				r.setSlug(slug.isBlank() ? r.getTitle().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+",
						"-").replaceAll("(^-|-$)", "") : slug);
				String sku = row.getOrDefault("sku", "");
				r.setSku(sku.isBlank() ? "IMP-" + Long.toString(System.nanoTime(), 36).toUpperCase(
						java.util.Locale.ROOT) + line : sku);
				r.setStatus(row.getOrDefault("status", "").isBlank() ? "draft" : row.get("status"));
				r.setPrice(new BigDecimal(row.getOrDefault("price", "").isBlank() ? "-1" : row.get("price")));
				String compare = row.getOrDefault("compareatprice", "");
				r.setCompareAtPrice(compare.isBlank() ? null : new BigDecimal(compare));
				r.setStock(Integer.parseInt(row.getOrDefault("stock", "").isBlank() ? "0" : row.get("stock")));
				r.setDescription(row.getOrDefault("description", ""));
				String tags = row.getOrDefault("tags", "");
				r.setTags(tags.isBlank() ? new java.util.ArrayList<>() : new java.util.ArrayList<>(java.util.Arrays
						.stream(tags.split(";")).map(String::trim).filter(t -> !t.isEmpty()).toList()));
				String cat = row.getOrDefault("category", "").toLowerCase(java.util.Locale.ROOT);
				if (!byName.containsKey(cat)) {
					throw new IllegalArgumentException("category \"" + row.getOrDefault("category", "")
							+ "\" does not exist");
				}
				r.setCategoryId(byName.get(cat));
				if (r.getTitle().trim().length() < 2 || r.getTitle().length() > 120) {
					throw new IllegalArgumentException("title: must be between 2 and 120 characters");
				}
				if (r.getPrice().signum() < 0) {
					throw new IllegalArgumentException("price: required and must not be negative");
				}
				if (r.getStock() < 0) {
					throw new IllegalArgumentException("stock: must not be negative");
				}
				if (dryRun) {
					// the real import rejects a taken SKU or slug; the check must say the same
					if (!products.skuAvailable(storeId, r.getSku(), null).available() || !seenSkus.add(r.getSku())) {
						throw new IllegalArgumentException("sku: this SKU is already used by another product");
					}
					if (!products.slugAvailable(storeId, r.getSlug(), null).available()
							|| !seenSlugs.add(r.getSlug())) {
						throw new IllegalArgumentException("slug: this slug is already used by another product");
					}
				} else {
					products.create(storeId, user.getId(), r, ip(http), agent(http));
				}
				created++;
			} catch (com.attia.advanced_auth_api.exception.ApiException ex) {
				errors.add(Map.of("row", line, "message", ex.getReason() == null ? "invalid row" : ex.getReason()));
			} catch (RuntimeException ex) {
				errors.add(Map.of("row", line, "message", ex instanceof NumberFormatException
						? "price, compareAtPrice and stock must be numbers" : String.valueOf(ex.getMessage())));
			}
		}
		return ResponseEntity.ok(ApiResponse.success(dryRun ? "Checked" : "Imported",
				new ImportResult(rows.size(), created, dryRun, errors)));
	}

	@PostMapping("/bulk")
	public ResponseEntity<ApiResponse<BulkResult>> bulk(@PathVariable String storeId,
			@RequestBody BulkRequest request, Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		BulkResult result = products.bulk(storeId, user.getId(), request, ip(http), agent(http));
		return ResponseEntity.ok(ApiResponse.success(result.failed().isEmpty() ? "Done"
				: "Done with " + result.failed().size() + " failure(s)", result));
	}

	private ResponseEntity<ApiResponse<ProductView>> etag(ProductDocument product, String message, HttpStatus status) {
		return ResponseEntity.status(status).eTag(ProductService.etag(product))
				.body(ApiResponse.success(message, products.view(product)));
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}

	private static String agent(HttpServletRequest request) {
		return request.getHeader(HttpHeaders.USER_AGENT);
	}
}
