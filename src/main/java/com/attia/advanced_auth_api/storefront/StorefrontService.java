package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.catalog.CatalogDtos.VariantDto;
import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.CategoryRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductService;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.media.MediaAssetRepository;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.AvailabilityView;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.Breadcrumb;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.CatalogQuery;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.CategoryFacet;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.CategoryRef;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.DomainView;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.Facets;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.HomeData;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.Identity;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.Nav;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.NavCategory;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PageRef;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PageView;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PriceRange;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.ProductDetail;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.ProductPage;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicCategory;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicImage;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicSettings;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.SearchSuggestions;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.StoreConfig;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDesignRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The read side of the shopper API (T-01 … T-19). The catalogue of a store is small (a store is generated with a
 * few dozen products), so a request loads the active products once and filters, sorts, pages and builds the facets
 * in memory: one code path, exact facet counts, no query-planner surprises. Capped at {@value #MAX_PRODUCTS}.
 */
@Service
public class StorefrontService {
	static final int MAX_PRODUCTS = 2000;
	private static final int DEFAULT_PAGE_SIZE = 24;
	private static final int MAX_PAGE_SIZE = 60;
	private static final Set<String> SORTS = Set.of("featured", "low", "high", "new", "rated");

	private final StoreRepository stores;
	private final StoreDesignRepository designs;
	private final CategoryRepository categories;
	private final MediaAssetRepository assets;
	private final MediaService media;
	private final MongoTemplate mongo;

	public StorefrontService(StoreRepository stores, StoreDesignRepository designs, CategoryRepository categories,
			MediaAssetRepository assets, MediaService media, MongoTemplate mongo) {
		this.stores = stores;
		this.designs = designs;
		this.categories = categories;
		this.assets = assets;
		this.media = media;
		this.mongo = mongo;
	}

	// ------------------------------------------------------------------ store resolution

	/** The live store behind {@code key} (id, slug or domain). {@code _} plus {@code X-Store-Domain} also works. */
	public StoreDocument resolve(String key, String domainHeader) {
		String wanted = "_".equals(key) && domainHeader != null && !domainHeader.isBlank() ? domainHeader : key;
		StoreDocument store = find(wanted == null ? "" : wanted.trim());
		if (store == null || !StoreDocument.LIVE.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Store not found");
		}
		return store;
	}

	private StoreDocument find(String key) {
		if (ObjectId.isValid(key)) {
			Optional<StoreDocument> byId = stores.findById(key);
			if (byId.isPresent()) {
				return byId.get();
			}
		}
		String lower = key.toLowerCase(Locale.ROOT);
		Optional<StoreDocument> bySlug = stores.findBySlug(lower);
		if (bySlug.isPresent()) {
			return bySlug.get();
		}
		String domain = lower.startsWith("www.") ? lower.substring(4) : lower;
		return stores.findByDomainKey(domain).orElse(null);
	}

	// ------------------------------------------------------------------ T-01 … T-03

	public StoreConfig config(StoreDocument store) {
		StoreDocument.Identity i = store.getIdentity();
		StoreDocument.Settings s = store.getSettings();
		String logoUrl = i.getLogoAssetId() == null ? null : assets.findById(i.getLogoAssetId())
				.map(a -> media.absolute(a.getUrl())).orElse(null);
		List<NavCategory> nav = visibleCategories(store.getId()).stream()
				.map(c -> new NavCategory(c.getName(), c.getSlug())).toList();
		long version = store.getUpdatedAt() == null ? 0 : store.getUpdatedAt().toEpochMilli();
		return new StoreConfig(store.getId(), store.getSlug(),
				new Identity(i.getName(), i.getSlogan(), i.getDescription(), logoUrl, i.getLogoDataUrl(),
						i.getLogoMode(), i.getBusinessType(), i.getLanguage(), i.getCurrency(), i.getCountry(),
						i.getSocials(), i.getEmail(), i.getPhone()),
				design(store),
				new PublicSettings(s.getTaxRate(), s.getShippingFlatRate(), s.getFreeShippingOver(),
						s.isPickupEnabled(), s.getPaymentMethods(), s.getCheckoutStyle(), s.getFooterText(),
						s.getPages()),
				new DomainView(store.getDomain() == null ? null : store.getDomain().getName()),
				new Nav(nav), store.getPublishedDesignVersion() + "-" + version);
	}

	public DesignConfig design(StoreDocument store) {
		if (store.getPublishedDesignVersion() == null) {
			return null;
		}
		return designs.findByStoreIdAndVersion(store.getId(), store.getPublishedDesignVersion())
				.map(StoreDesignDocument::getConfig).orElse(null);
	}

	public PageView page(StoreDocument store, String pageId) {
		String id = pageId == null ? "" : pageId.toLowerCase(Locale.ROOT);
		StoreDocument.Settings s = store.getSettings();
		String body = s.getLegal() == null ? null : s.getLegal().get(id);
		boolean enabled = s.getPages() != null && s.getPages().stream().anyMatch(id::equalsIgnoreCase);
		if (body == null || !enabled) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Page not found");
		}
		String custom = s.getPageTitles() == null ? null : s.getPageTitles().get(id);
		return new PageView(id, custom == null || custom.isBlank() ? com.attia.advanced_auth_api.settings.StaticPages.defaultTitle(id) : custom, body);
	}

	private static String title(String id) {
		return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
	}

	// ------------------------------------------------------------------ catalogue loading

	private List<CategoryDocument> visibleCategories(String storeId) {
		return categories.findByStoreIdOrderByPositionAsc(storeId).stream().filter(CategoryDocument::isVisible)
				.toList();
	}

	/** Active products in visible categories, oldest first (the order the merchant created them). */
	private List<ProductDocument> catalogue(String storeId, Map<String, CategoryDocument> visible) {
		List<ProductDocument> all = mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("deletedAt")
				.is(null).and("status").is("active")).with(Sort.by(Sort.Direction.ASC, "_id")).limit(MAX_PRODUCTS),
				ProductDocument.class);
		return all.stream().filter(p -> visible.containsKey(p.getCategoryId())).toList();
	}

	private Map<String, CategoryDocument> visibleById(String storeId) {
		Map<String, CategoryDocument> map = new LinkedHashMap<>();
		visibleCategories(storeId).forEach(c -> map.put(c.getId(), c));
		return map;
	}

	// ------------------------------------------------------------------ T-10, T-11

	public List<PublicCategory> categories(StoreDocument store) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		Map<String, Long> counts = catalogue(store.getId(), visible).stream()
				.collect(Collectors.groupingBy(ProductDocument::getCategoryId, Collectors.counting()));
		return visible.values().stream().map(c -> publicCategory(c, counts.getOrDefault(c.getId(), 0L))).toList();
	}

	public PublicCategory category(StoreDocument store, String slug) {
		return categories(store).stream().filter(c -> c.slug().equals(slug)).findFirst()
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Category not found"));
	}

	private PublicCategory publicCategory(CategoryDocument c, long count) {
		String image = c.getImageAssetId() == null ? null : assets.findById(c.getImageAssetId())
				.map(a -> media.absolute(a.getUrl())).orElse(null);
		return new PublicCategory(c.getId(), c.getSlug(), c.getName(), c.getDescription(), c.getArt(), image, count);
	}

	// ------------------------------------------------------------------ T-12, T-17

	public ProductPage products(StoreDocument store, CatalogQuery query) {
		if (query.sort() != null && !query.sort().isBlank() && !SORTS.contains(query.sort())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
					"sort must be one of featured, low, high, new, rated");
		}
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		List<ProductDocument> all = catalogue(store.getId(), visible);
		Set<String> categoryIds = categoryIds(query.category(), visible);

		// the sidebar facets describe the search and category the shopper is in, not the filters they toggle
		List<ProductDocument> forFacets = all.stream().filter(p -> matchesText(p, query.q())).toList();
		Facets facets = facets(forFacets.stream().filter(p -> categoryIds == null
				|| categoryIds.contains(p.getCategoryId())).toList(), forFacets, visible);

		List<ProductDocument> hits = forFacets.stream()
				.filter(p -> categoryIds == null || categoryIds.contains(p.getCategoryId()))
				.filter(p -> query.minPrice() == null || p.getPrice().compareTo(query.minPrice()) >= 0)
				.filter(p -> query.maxPrice() == null || p.getPrice().compareTo(query.maxPrice()) <= 0)
				.filter(p -> query.tag() == null || query.tag().isBlank()
						|| p.getTags().contains(query.tag().trim().toLowerCase(Locale.ROOT)))
				.filter(p -> !query.inStock() || p.getStock() > 0)
				.filter(p -> !query.onSale() || (p.getCompareAtPrice() != null
						&& p.getCompareAtPrice().compareTo(p.getPrice()) > 0))
				.filter(p -> query.rating() == null || p.getRating() >= query.rating())
				.filter(p -> matchesOptions(p, query.options()))
				.sorted(comparator(query.sort())).toList();

		int size = query.pageSize() <= 0 ? DEFAULT_PAGE_SIZE : Math.min(query.pageSize(), MAX_PAGE_SIZE);
		int page = Math.max(query.page(), 1);
		int from = Math.min((page - 1) * size, hits.size());
		List<PublicProduct> items = hits.subList(from, Math.min(from + size, hits.size())).stream()
				.map(p -> publicProduct(p, visible)).toList();
		return new ProductPage(items, page, size, hits.size(), (int) Math.ceil(hits.size() / (double) size), facets);
	}

	private static Set<String> categoryIds(String csv, Map<String, CategoryDocument> visible) {
		if (csv == null || csv.isBlank()) {
			return null;
		}
		Set<String> slugs = new LinkedHashSet<>();
		for (String slug : csv.split(",")) {
			slugs.add(slug.trim().toLowerCase(Locale.ROOT));
		}
		return visible.values().stream().filter(c -> slugs.contains(c.getSlug())).map(CategoryDocument::getId)
				.collect(Collectors.toSet());
	}

	private static boolean matchesText(ProductDocument p, String q) {
		if (q == null || q.isBlank()) {
			return true;
		}
		String needle = q.trim().toLowerCase(Locale.ROOT);
		return p.getTitle().toLowerCase(Locale.ROOT).contains(needle)
				|| (p.getDescription() != null && p.getDescription().toLowerCase(Locale.ROOT).contains(needle))
				|| p.getTags().stream().anyMatch(t -> t.contains(needle))
				|| (p.getSku() != null && p.getSku().toLowerCase(Locale.ROOT).contains(needle));
	}

	private static boolean matchesOptions(ProductDocument p, Map<String, String> options) {
		if (options == null || options.isEmpty()) {
			return true;
		}
		for (Map.Entry<String, String> wanted : options.entrySet()) {
			Set<String> values = Set.of(wanted.getValue().toLowerCase(Locale.ROOT).split(","));
			boolean ok = p.getVariants().stream()
					.filter(v -> v.getId().equalsIgnoreCase(wanted.getKey())
							|| v.getName().equalsIgnoreCase(wanted.getKey()))
					.anyMatch(v -> v.getOptions().stream().anyMatch(o -> values.contains(o.toLowerCase(Locale.ROOT))));
			if (!ok) {
				return false;
			}
		}
		return true;
	}

	/** {@code featured} is the merchant's order; {@code new} is that order reversed (like the storefront today). */
	private static Comparator<ProductDocument> comparator(String sort) {
		Comparator<ProductDocument> byId = Comparator.comparing(ProductDocument::getId);
		return switch (sort == null ? "featured" : sort) {
			case "low" -> Comparator.comparing(ProductDocument::getPrice).thenComparing(byId);
			case "high" -> Comparator.comparing(ProductDocument::getPrice).reversed().thenComparing(byId);
			case "rated" -> Comparator.comparingDouble(ProductDocument::getRating).reversed().thenComparing(byId);
			case "new" -> byId.reversed();
			default -> byId;
		};
	}

	private Facets facets(List<ProductDocument> inCategory, List<ProductDocument> inSearch,
			Map<String, CategoryDocument> visible) {
		Map<String, Integer> perCategory = new HashMap<>();
		inSearch.forEach(p -> perCategory.merge(p.getCategoryId(), 1, Integer::sum));
		List<CategoryFacet> categoryFacets = visible.values().stream()
				.map(c -> new CategoryFacet(c.getSlug(), perCategory.getOrDefault(c.getId(), 0)))
				.filter(f -> f.count() > 0).toList();
		BigDecimal min = inCategory.stream().map(ProductDocument::getPrice).min(Comparator.naturalOrder())
				.orElse(BigDecimal.ZERO);
		BigDecimal max = inCategory.stream().map(ProductDocument::getPrice).max(Comparator.naturalOrder())
				.orElse(BigDecimal.ZERO);
		Map<String, TreeSet<String>> options = new TreeMap<>();
		TreeSet<String> tags = new TreeSet<>();
		for (ProductDocument p : inCategory) {
			tags.addAll(p.getTags());
			for (ProductDocument.Variant v : p.getVariants()) {
				options.computeIfAbsent(v.getName(), k -> new TreeSet<>()).addAll(v.getOptions());
			}
		}
		Map<String, List<String>> optionLists = new LinkedHashMap<>();
		options.forEach((k, v) -> optionLists.put(k, new ArrayList<>(v)));
		return new Facets(categoryFacets, new PriceRange(min, max), optionLists, new ArrayList<>(tags));
	}

	// ------------------------------------------------------------------ T-13 … T-19

	public ProductDetail product(StoreDocument store, String slug) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		ProductDocument p = activeBySlug(store.getId(), slug, visible);
		CategoryDocument category = visible.get(p.getCategoryId());
		List<Breadcrumb> crumbs = new ArrayList<>();
		crumbs.add(new Breadcrumb("Home", "/"));
		crumbs.add(new Breadcrumb(category.getName(), "/collections/" + category.getSlug()));
		crumbs.add(new Breadcrumb(p.getTitle(), "/products/" + p.getSlug()));
		Map<String, Object> ld = new LinkedHashMap<>();
		ld.put("@context", "https://schema.org");
		ld.put("@type", "Product");
		ld.put("name", p.getTitle());
		ld.put("sku", p.getSku());
		ld.put("description", p.getDescription());
		Map<String, Object> offer = new LinkedHashMap<>();
		offer.put("@type", "Offer");
		offer.put("price", p.getPrice());
		offer.put("priceCurrency", store.getIdentity().getCurrency());
		offer.put("availability", p.getStock() > 0 ? "https://schema.org/InStock" : "https://schema.org/OutOfStock");
		ld.put("offers", offer);
		if (p.getReviewCount() > 0) {
			ld.put("aggregateRating", Map.of("@type", "AggregateRating", "ratingValue", p.getRating(),
					"reviewCount", p.getReviewCount()));
		}
		return new ProductDetail(publicProduct(p, visible), crumbs, ld);
	}

	private ProductDocument activeBySlug(String storeId, String slug, Map<String, CategoryDocument> visible) {
		ProductDocument p = mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("slug")
				.is(slug == null ? "" : slug).and("deletedAt").is(null).and("status").is("active")),
				ProductDocument.class);
		if (p == null || !visible.containsKey(p.getCategoryId())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Product not found");
		}
		return p;
	}

	public List<PublicProduct> related(StoreDocument store, String slug, int limit) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		ProductDocument base = activeBySlug(store.getId(), slug, visible);
		int max = Math.max(1, Math.min(limit, 12));
		return catalogue(store.getId(), visible).stream().filter(p -> !p.getId().equals(base.getId()))
				.sorted(Comparator.comparingInt((ProductDocument p) -> -score(base, p))
						.thenComparing(ProductDocument::getId))
				.limit(max).map(p -> publicProduct(p, visible)).toList();
	}

	/** Same category counts most, shared tags add up. */
	private static int score(ProductDocument base, ProductDocument other) {
		int score = base.getCategoryId().equals(other.getCategoryId()) ? 10 : 0;
		for (String tag : other.getTags()) {
			if (base.getTags().contains(tag)) {
				score++;
			}
		}
		return score;
	}

	/** T-15 and T-18: hydrates ids kept in localStorage, in the order asked, silently skipping dead ones. */
	public List<PublicProduct> byIds(StoreDocument store, String csv, int max) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		List<String> ids = new ArrayList<>();
		if (csv != null) {
			for (String id : csv.split(",")) {
				String clean = id.trim();
				if (ObjectId.isValid(clean) && !ids.contains(clean) && ids.size() < max) {
					ids.add(clean);
				}
			}
		}
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<String, ProductDocument> found = mongo.find(Query.query(Criteria.where("storeId").is(store.getId())
				.and("_id").in(ids.stream().map(ObjectId::new).toList()).and("deletedAt").is(null).and("status")
				.is("active")), ProductDocument.class).stream()
				.collect(Collectors.toMap(ProductDocument::getId, p -> p));
		return ids.stream().map(found::get).filter(p -> p != null && visible.containsKey(p.getCategoryId()))
				.map(p -> publicProduct(p, visible)).toList();
	}

	public AvailabilityView availability(StoreDocument store, String slug, Map<String, String> selections) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		ProductDocument p = activeBySlug(store.getId(), slug, visible);
		boolean valid = true;
		for (Map.Entry<String, String> entry : selections.entrySet()) {
			valid &= p.getVariants().stream().anyMatch(v -> v.getId().equalsIgnoreCase(entry.getKey())
					&& v.getOptions().contains(entry.getValue()));
		}
		return new AvailabilityView(p.getId(), p.getStock(), stockState(p), valid && p.getStock() > 0,
				Math.min(p.getStock(), 99));
	}

	// ------------------------------------------------------------------ T-16, T-07

	public SearchSuggestions suggestions(StoreDocument store, String q, int limit) {
		String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
		int max = Math.max(1, Math.min(limit, 20));
		if (needle.isEmpty()) {
			return new SearchSuggestions(List.of(), List.of(), List.of());
		}
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		List<PublicProduct> found = catalogue(store.getId(), visible).stream().filter(p -> matchesText(p, needle))
				.sorted(Comparator.comparing((ProductDocument p) -> !p.getTitle().toLowerCase(Locale.ROOT)
						.startsWith(needle)).thenComparing(ProductDocument::getId))
				.limit(max).map(p -> publicProduct(p, visible)).toList();
		List<PublicCategory> cats = categories(store).stream()
				.filter(c -> c.name().toLowerCase(Locale.ROOT).contains(needle)).limit(max).toList();
		List<PageRef> pages = store.getSettings().getPages().stream().map(id -> id.toLowerCase(Locale.ROOT))
				.filter(id -> id.contains(needle)).map(id -> new PageRef(id, title(id))).limit(max).toList();
		return new SearchSuggestions(found, cats, pages);
	}

	public HomeData home(StoreDocument store) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		List<ProductDocument> all = catalogue(store.getId(), visible);
		List<PublicProduct> featured = all.stream().sorted(Comparator.comparingDouble(ProductDocument::getRating)
				.reversed().thenComparing(ProductDocument::getId)).limit(8).map(p -> publicProduct(p, visible))
				.toList();
		List<PublicProduct> fresh = all.stream().sorted(Comparator.comparing(ProductDocument::getId).reversed())
				.limit(8).map(p -> publicProduct(p, visible)).toList();
		Map<String, ProductDocument> byId = all.stream().collect(Collectors.toMap(ProductDocument::getId, p -> p));
		List<PublicProduct> best = new ArrayList<>();
		for (String id : bestSellerIds(store.getId())) {
			if (byId.containsKey(id) && best.size() < 8) {
				best.add(publicProduct(byId.get(id), visible));
			}
		}
		if (best.isEmpty()) {
			best = featured;
		}
		return new HomeData(featured, fresh, best, categories(store));
	}

	private List<String> bestSellerIds(String storeId) {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("storeId").is(storeId).and("status").ne("cancelled")),
				Aggregation.unwind("lines"),
				Aggregation.group("lines.productId").sum("lines.quantity").as("sold"),
				Aggregation.sort(Sort.Direction.DESC, "sold"), Aggregation.limit(24));
		return mongo.aggregate(aggregation, "orders", Document.class).getMappedResults().stream()
				.map(d -> d.getString("_id")).toList();
	}

	// ------------------------------------------------------------------ mapping

	PublicProduct publicProduct(ProductDocument p, Map<String, CategoryDocument> visible) {
		CategoryDocument c = visible.get(p.getCategoryId());
		return new PublicProduct(p.getId(), p.getSlug(), p.getTitle(), p.getDescription(), p.getPrice(),
				p.getCompareAtPrice(), p.getStock(), stockState(p), p.getSku(), p.getCategoryId(),
				c == null ? null : new CategoryRef(c.getSlug(), c.getName()),
				p.getImages().stream().map(i -> new PublicImage(media.absolute(i.getUrl()), i.getArt(), i.getAlt()))
						.toList(),
				p.getTags(), p.getRating(), p.getReviewCount(),
				p.getVariants().stream().map(v -> {
					VariantDto dto = new VariantDto();
					dto.setId(v.getId());
					dto.setName(v.getName());
					dto.setOptions(new ArrayList<>(v.getOptions()));
					return dto;
				}).toList(), p.getSeoTitle(), p.getSeoDescription(), p.getCreatedAt());
	}

	static String stockState(ProductDocument p) {
		if (p.getStock() <= 0) {
			return "out";
		}
		int threshold = p.getLowStockThreshold() == null ? ProductService.DEFAULT_LOW_STOCK : p.getLowStockThreshold();
		return p.getStock() <= threshold ? "low" : "in-stock";
	}
}
