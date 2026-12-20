package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.design.DesignAdminService;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.AvailabilityView;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.CatalogQuery;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.HomeData;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PageView;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.ProductDetail;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.ProductPage;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicCategory;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.SearchSuggestions;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.StoreConfig;
import com.attia.advanced_auth_api.store.StoreDocument;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** T-01 … T-19: everything a shopper reads. No sign-in; the store must be live. */
@RestController
@RequestMapping("/api/v1/public/stores/{storeKey}")
public class StorefrontController {
	private final StorefrontService storefront;
	private final PublicCache cache;

	private final DesignAdminService designAdmin;

	public StorefrontController(StorefrontService storefront, PublicCache cache, DesignAdminService designAdmin) {
		this.storefront = storefront;
		this.cache = cache;
		this.designAdmin = designAdmin;
	}

	private StoreDocument store(String key, String domain) {
		return storefront.resolve(key, domain);
	}

	/** Resolves the store, then answers from the per-store-version cache or computes it once. */
	private <T> ResponseEntity<ApiResponse<T>> cached(HttpServletRequest request, String storeKey, String domain,
			Function<StoreDocument, T> compute) {
		StoreDocument store = store(storeKey, domain);
		return cache.cached(request, store.getId(), () -> compute.apply(store));
	}

	/**
	 * The published design is what shoppers get. {@code ?preview=<token>} (E-07) swaps in the unpublished design
	 * the token was signed for; such answers are never cached.
	 */
	@GetMapping("/config")
	public ResponseEntity<ApiResponse<StoreConfig>> config(@PathVariable String storeKey,
			@RequestParam(name = "preview", required = false) String preview,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		if (preview != null && !preview.isBlank()) {
			StoreConfig config = storefront.config(store);
			return designAdmin.previewDesign(store.getId(), preview).map(d -> ResponseEntity.ok()
					.header("Cache-Control", "no-store").body(ApiResponse.success("OK", new StoreConfig(config.id(),
							config.slug(), config.identity(), d, config.settings(), config.domain(), config.nav(),
							"preview")))).orElseGet(() -> ResponseEntity.ok().header("Cache-Control", "no-store")
									.body(ApiResponse.success("OK", config)));
		}
		return cache.cached(request, store.getId(), () -> storefront.config(store));
	}

	@GetMapping("/design")
	public ResponseEntity<ApiResponse<DesignConfig>> design(@PathVariable String storeKey,
			@RequestParam(name = "preview", required = false) String preview,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		if (preview != null && !preview.isBlank()) {
			DesignConfig d = designAdmin.previewDesign(store.getId(), preview).orElseGet(() -> storefront.design(store));
			return ResponseEntity.ok().header("Cache-Control", "no-store").body(ApiResponse.success("OK", d));
		}
		return cache.cached(request, store.getId(), () -> storefront.design(store));
	}

	@GetMapping("/pages/{pageId}")
	public ResponseEntity<ApiResponse<PageView>> page(@PathVariable String storeKey, @PathVariable String pageId,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.page(s, pageId));
	}

	@GetMapping("/home")
	public ResponseEntity<ApiResponse<HomeData>> home(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.home(s));
	}

	@GetMapping("/categories")
	public ResponseEntity<ApiResponse<List<PublicCategory>>> categories(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.categories(s));
	}

	@GetMapping("/categories/{slug}")
	public ResponseEntity<ApiResponse<PublicCategory>> category(@PathVariable String storeKey,
			@PathVariable String slug, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.category(s, slug));
	}

	/** T-12. {@code option[Color]=Red} filters on a variant option; every other filter is a plain parameter. */
	@GetMapping("/products")
	public ResponseEntity<ApiResponse<ProductPage>> products(@PathVariable String storeKey,
			@RequestParam(name = "category", required = false) String category,
			@RequestParam(name = "q", required = false) String q,
			@RequestParam(name = "minPrice", required = false) BigDecimal minPrice,
			@RequestParam(name = "maxPrice", required = false) BigDecimal maxPrice,
			@RequestParam(name = "tag", required = false) String tag,
			@RequestParam(name = "inStock", defaultValue = "false") boolean inStock,
			@RequestParam(name = "onSale", defaultValue = "false") boolean onSale,
			@RequestParam(name = "rating", required = false) Double rating,
			@RequestParam(name = "sort", required = false) String sort,
			@RequestParam(name = "page", defaultValue = "1") int page,
			@RequestParam(name = "pageSize", defaultValue = "24") int pageSize,
			@RequestParam Map<String, String> all,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		CatalogQuery query = new CatalogQuery(category, q, minPrice, maxPrice, tag, CheckoutService.selections(all,
				"option"), inStock, onSale, rating, sort, page, pageSize);
		return cached(request, storeKey, domain, s -> storefront.products(s, query));
	}

	@GetMapping("/products/recently-viewed")
	public ResponseEntity<ApiResponse<List<PublicProduct>>> recentlyViewed(@PathVariable String storeKey,
			@RequestParam(name = "ids", required = false) String ids,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.byIds(s, ids, 12));
	}

	@GetMapping("/products/batch")
	public ResponseEntity<ApiResponse<List<PublicProduct>>> batch(@PathVariable String storeKey,
			@RequestParam(name = "ids", required = false) String ids,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.byIds(s, ids, 50));
	}

	@GetMapping("/products/{slug}")
	public ResponseEntity<ApiResponse<ProductDetail>> product(@PathVariable String storeKey,
			@PathVariable String slug, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.product(s, slug));
	}

	@GetMapping("/products/{slug}/related")
	public ResponseEntity<ApiResponse<List<PublicProduct>>> related(@PathVariable String storeKey,
			@PathVariable String slug, @RequestParam(name = "limit", defaultValue = "4") int limit,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.related(s, slug, limit));
	}

	@GetMapping("/products/{slug}/availability")
	public ResponseEntity<ApiResponse<AvailabilityView>> availability(@PathVariable String storeKey,
			@PathVariable String slug, @RequestParam Map<String, String> all,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		// live stock for add-to-cart: never from the shared cache
		return cache.respond(request, storefront.availability(store(storeKey, domain), slug,
				new LinkedHashMap<>(CheckoutService.selections(all, "selections"))));
	}

	@GetMapping("/search")
	public ResponseEntity<ApiResponse<SearchSuggestions>> search(@PathVariable String storeKey,
			@RequestParam(name = "q", defaultValue = "") String q,
			@RequestParam(name = "limit", defaultValue = "6") int limit,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		return cached(request, storeKey, domain, s -> storefront.suggestions(s, q, limit));
	}

	/** T-17: the results page; same filters and sort as T-12, {@code q} is what the shopper typed. */
	@GetMapping("/search/results")
	public ResponseEntity<ApiResponse<ProductPage>> results(@PathVariable String storeKey,
			@RequestParam(name = "q", defaultValue = "") String q,
			@RequestParam(name = "category", required = false) String category,
			@RequestParam(name = "minPrice", required = false) BigDecimal minPrice,
			@RequestParam(name = "maxPrice", required = false) BigDecimal maxPrice,
			@RequestParam(name = "tag", required = false) String tag,
			@RequestParam(name = "inStock", defaultValue = "false") boolean inStock,
			@RequestParam(name = "onSale", defaultValue = "false") boolean onSale,
			@RequestParam(name = "rating", required = false) Double rating,
			@RequestParam(name = "sort", required = false) String sort,
			@RequestParam(name = "page", defaultValue = "1") int page,
			@RequestParam(name = "pageSize", defaultValue = "24") int pageSize,
			@RequestParam Map<String, String> all,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		CatalogQuery query = new CatalogQuery(category, q, minPrice, maxPrice, tag, CheckoutService.selections(all,
				"option"), inStock, onSale, rating, sort, page, pageSize);
		return cached(request, storeKey, domain, s -> storefront.products(s, query));
	}
}
