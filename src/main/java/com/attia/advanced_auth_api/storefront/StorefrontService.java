package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.catalog.CatalogDtos.VariantDto;
import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.CategoryRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductService;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.media.MediaAssetDocument;
import com.attia.advanced_auth_api.media.MediaAssetRepository;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.reference.ReferenceData;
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
import com.fasterxml.jackson.core.type.TypeReference;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.ComparisonOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The read side of the shopper API (T-01 … T-19). A request pages, filters and counts in Mongo (indexes, skip/limit,
 * aggregation) and never loads the catalogue.
 */
@Service
public class StorefrontService {
	private static final int DEFAULT_PAGE_SIZE = 24;
	private static final int MAX_PAGE_SIZE = 60;
	private static final Set<String> SORTS = Set.of("featured", "low", "high", "new", "rated");

	private final StoreRepository stores;
	private final StoreDesignRepository designs;
	private final CategoryRepository categories;
	private final MediaAssetRepository assets;
	private final MediaService media;
	private final MongoTemplate mongo;
	private final PublicCache parts;

	public StorefrontService(StoreRepository stores, StoreDesignRepository designs, CategoryRepository categories,
			MediaAssetRepository assets, MediaService media, MongoTemplate mongo, PublicCache parts) {
		this.parts = parts;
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
						s.isPickupEnabled(), ReferenceData.acceptedPayments(s.getPaymentMethods()),
						s.getCheckoutStyle(), s.getFooterText(), s.getPages()),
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

	// ------------------------------------------------------------------ catalogue queries
	// Everything below runs in Mongo (indexes, skip/limit, aggregation): a request never loads the catalogue.

	private List<CategoryDocument> visibleCategories(String storeId) {
		return categories.findByStoreIdOrderByPositionAsc(storeId).stream().filter(CategoryDocument::isVisible)
				.toList();
	}

	private Map<String, CategoryDocument> visibleById(String storeId) {
		Map<String, CategoryDocument> map = new LinkedHashMap<>();
		visibleCategories(storeId).forEach(c -> map.put(c.getId(), c));
		return map;
	}

	/** Active, not deleted, in one of {@code categoryIds}. Matches the products_store_status_category_* indexes. */
	private static Criteria scope(String storeId, Collection<String> categoryIds) {
		return Criteria.where("storeId").is(storeId).and("deletedAt").is(null).and("status").is("active")
				.and("categoryId").in(categoryIds);
	}

	private static Criteria allOf(List<Criteria> parts) {
		return parts.size() == 1 ? parts.get(0) : new Criteria().andOperator(parts.toArray(new Criteria[0]));
	}

	private static Criteria text(String q) {
		Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
		return new Criteria().orOperator(Criteria.where("title").regex(p), Criteria.where("description").regex(p),
				Criteria.where("tags").regex(p), Criteria.where("sku").regex(p));
	}

	private static Sort sortFor(String sort) {
		return switch (sort == null ? "featured" : sort) {
			case "low" -> Sort.by(Sort.Direction.ASC, "price", "_id");
			case "high" -> Sort.by(Sort.Order.desc("price"), Sort.Order.asc("_id"));
			case "rated" -> Sort.by(Sort.Order.desc("rating"), Sort.Order.asc("_id"));
			case "new" -> Sort.by(Sort.Direction.DESC, "_id");
			default -> Sort.by(Sort.Direction.ASC, "_id");
		};
	}

	private List<ProductDocument> find(Criteria criteria, Sort sort, int limit) {
		return mongo.find(Query.query(criteria).with(sort).limit(limit), ProductDocument.class);
	}

	// ------------------------------------------------------------------ T-10, T-11

	public List<PublicCategory> categories(StoreDocument store) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		return categoriesWith(visible, countsPerCategory(store.getId(), visible, null));
	}

	private List<PublicCategory> categoriesWith(Map<String, CategoryDocument> visible, Map<String, Long> counts) {
		return visible.values().stream().map(c -> publicCategory(c, counts.getOrDefault(c.getId(), 0L))).toList();
	}

	private Map<String, Long> countsPerCategory(String storeId, Map<String, CategoryDocument> visible, String q) {
		String needle = q == null || q.isBlank() ? "" : q.trim().toLowerCase(Locale.ROOT);
		return parts.memo(storeId, "counts:" + visible.keySet() + ":" + needle, new TypeReference<Map<String, Long>>() { },
				() -> countsPerCategoryUncached(storeId, visible, q));
	}

	private Map<String, Long> countsPerCategoryUncached(String storeId, Map<String, CategoryDocument> visible, String q) {
		List<Criteria> parts = new ArrayList<>(List.of(scope(storeId, visible.keySet())));
		if (q != null && !q.isBlank()) {
			parts.add(text(q));
		}
		Map<String, Long> counts = new HashMap<>();
		mongo.aggregate(Aggregation.newAggregation(ProductDocument.class, Aggregation.match(allOf(parts)),
				Aggregation.group("categoryId").count().as("n")), Document.class).getMappedResults()
				.forEach(d -> counts.put(d.getString("_id"), ((Number) d.get("n")).longValue()));
		return counts;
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
		String storeId = store.getId();
		Map<String, CategoryDocument> visible = visibleById(storeId);
		Set<String> requested = categoryIds(query.category(), visible);
		Set<String> inScope = requested == null ? visible.keySet() : requested;

		// the sidebar facets describe the search and category the shopper is in, not the filters they toggle
		List<Criteria> inCategory = new ArrayList<>(List.of(scope(storeId, inScope)));
		if (query.q() != null && !query.q().isBlank()) {
			inCategory.add(text(query.q()));
		}
		Facets facets = parts.memo(storeId, "facets:" + inScope.stream().sorted().toList() + ":"
				+ (query.q() == null ? "" : query.q().trim().toLowerCase(Locale.ROOT)), new TypeReference<Facets>() { },
				() -> facets(storeId, visible, query.q(), allOf(inCategory)));

		List<Criteria> hits = new ArrayList<>(inCategory);
		if (query.minPrice() != null) {
			hits.add(Criteria.where("price").gte(query.minPrice()));
		}
		if (query.maxPrice() != null) {
			hits.add(Criteria.where("price").lte(query.maxPrice()));
		}
		if (query.tag() != null && !query.tag().isBlank()) {
			hits.add(Criteria.where("tags").is(query.tag().trim().toLowerCase(Locale.ROOT)));
		}
		if (query.inStock()) {
			hits.add(Criteria.where("stock").gt(0));
		}
		if (query.onSale()) {
			hits.add(Criteria.expr(ComparisonOperators.valueOf("compareAtPrice").greaterThan("price")));
		}
		if (query.rating() != null) {
			hits.add(Criteria.where("rating").gte(query.rating()));
		}
		if (query.options() != null) {
			query.options().forEach((key, value) -> hits.add(optionCriteria(key, value)));
		}
		Criteria hitCriteria = allOf(hits);

		int size = query.pageSize() <= 0 ? DEFAULT_PAGE_SIZE : Math.min(query.pageSize(), MAX_PAGE_SIZE);
		int page = Math.max(query.page(), 1);
		// with no filter beyond the category and the search, the per-category counts already say how many there are
		long total = hits.size() == inCategory.size()
				? inScope.stream().mapToLong(id -> countsPerCategory(storeId, visible, query.q()).getOrDefault(id, 0L)).sum()
				: mongo.count(Query.query(hitCriteria), ProductDocument.class);
		long from = Math.min((long) (page - 1) * size, total);
		List<PublicProduct> items = from >= total ? List.of() : publics(mongo.find(Query.query(hitCriteria)
				.with(sortFor(query.sort())).skip(from).limit(size), ProductDocument.class), visible);
		return new ProductPage(items, page, size, (int) total, (int) Math.ceil(total / (double) size), facets);
	}

	/** {@code option[Color]=Red,Blue}: some variant named (or id'd) Color has one of those options. */
	private static Criteria optionCriteria(String key, String values) {
		Pattern name = Pattern.compile("^" + Pattern.quote(key) + "$", Pattern.CASE_INSENSITIVE);
		String joined = Stream.of(values.split(",")).map(v -> Pattern.quote(v)).collect(Collectors.joining("|"));
		Pattern option = Pattern.compile("^(" + joined + ")$", Pattern.CASE_INSENSITIVE);
		return Criteria.where("variants").elemMatch(new Criteria().andOperator(
				new Criteria().orOperator(Criteria.where("id").regex(name), Criteria.where("name").regex(name)),
				Criteria.where("options").regex(option)));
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

	private static BigDecimal decimal(Object value) {
		if (value instanceof Decimal128 d) {
			return d.bigDecimalValue();
		}
		return value instanceof Number n ? new BigDecimal(n.toString()) : BigDecimal.ZERO;
	}

	private Facets facets(String storeId, Map<String, CategoryDocument> visible, String q, Criteria inCategory) {
		Map<String, Long> perCategory = countsPerCategory(storeId, visible, q);
		List<CategoryFacet> categoryFacets = visible.values().stream()
				.map(c -> new CategoryFacet(c.getSlug(), perCategory.getOrDefault(c.getId(), 0L).intValue()))
				.filter(f -> f.count() > 0).toList();
		BigDecimal min = BigDecimal.ZERO;
		BigDecimal max = BigDecimal.ZERO;
		List<Document> range = mongo.aggregate(Aggregation.newAggregation(ProductDocument.class,
				Aggregation.match(inCategory), Aggregation.group().min("price").as("min").max("price").as("max")),
				Document.class).getMappedResults();
		if (!range.isEmpty()) {
			min = decimal(range.get(0).get("min"));
			max = decimal(range.get(0).get("max"));
		}
		TreeSet<String> tags = new TreeSet<>();
		mongo.aggregate(Aggregation.newAggregation(ProductDocument.class, Aggregation.match(inCategory),
				Aggregation.unwind("tags"), Aggregation.group("tags")), Document.class).getMappedResults()
				.forEach(d -> tags.add(d.getString("_id")));
		Map<String, TreeSet<String>> options = new TreeMap<>();
		mongo.aggregate(Aggregation.newAggregation(ProductDocument.class, Aggregation.match(inCategory),
				Aggregation.unwind("variants"), Aggregation.unwind("variants.options"),
				Aggregation.group("variants.name", "variants.options")), Document.class).getMappedResults()
				.forEach(d -> {
					Iterator<Object> values = d.get("_id", Document.class).values().iterator();
					String name = String.valueOf(values.next());
					options.computeIfAbsent(name, k -> new TreeSet<>()).add(String.valueOf(values.next()));
				});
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
		return new ProductDetail(publics(List.of(p), visible).get(0), crumbs, ld);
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
		Criteria scope = scope(store.getId(), visible.keySet());
		Criteria notBase = Criteria.where("_id").ne(base.getId());
		Criteria like = base.getTags().isEmpty() ? Criteria.where("categoryId").is(base.getCategoryId())
				: new Criteria().orOperator(Criteria.where("categoryId").is(base.getCategoryId()),
						Criteria.where("tags").in(base.getTags()));
		List<ProductDocument> picked = new ArrayList<>(find(allOf(List.of(scope, notBase, like)),
				Sort.by(Sort.Direction.ASC, "_id"), 300).stream()
				.sorted(Comparator.comparingInt((ProductDocument p) -> -score(base, p))
						.thenComparing(ProductDocument::getId))
				.limit(max).toList());
		if (picked.size() < max) { // fewer matches than asked: top up with the oldest others, as before
			List<String> have = new ArrayList<>(picked.stream().map(ProductDocument::getId).toList());
			have.add(base.getId());
			picked.addAll(find(allOf(List.of(scope, Criteria.where("_id").nin(have))),
					Sort.by(Sort.Direction.ASC, "_id"), max - picked.size()));
		}
		return publics(picked, visible);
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
		return publics(ids.stream().map(found::get).filter(p -> p != null && visible.containsKey(p.getCategoryId()))
				.toList(), visible);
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
		List<PublicProduct> found = publics(find(allOf(List.of(scope(store.getId(), visible.keySet()), text(needle))),
				Sort.by(Sort.Direction.ASC, "_id"), 100).stream()
				.sorted(Comparator.comparing((ProductDocument p) -> !p.getTitle().toLowerCase(Locale.ROOT)
						.startsWith(needle)).thenComparing(ProductDocument::getId))
				.limit(max).toList(), visible);
		List<PublicCategory> cats = categoriesWith(visible, Map.of()).stream()
				.filter(c -> c.name().toLowerCase(Locale.ROOT).contains(needle)).limit(max).toList();
		List<PageRef> pages = store.getSettings().getPages().stream().map(id -> id.toLowerCase(Locale.ROOT))
				.filter(id -> id.contains(needle)).map(id -> new PageRef(id, title(id))).limit(max).toList();
		return new SearchSuggestions(found, cats, pages);
	}

	public HomeData home(StoreDocument store) {
		Map<String, CategoryDocument> visible = visibleById(store.getId());
		Criteria scope = scope(store.getId(), visible.keySet());
		List<PublicProduct> featured = publics(find(scope, Sort.by(Sort.Order.desc("rating"), Sort.Order.asc("_id")),
				8), visible);
		List<PublicProduct> fresh = publics(find(scope, Sort.by(Sort.Direction.DESC, "_id"), 8), visible);
		List<String> bestIds = bestSellerIds(store.getId());
		Map<String, ProductDocument> byId = bestIds.isEmpty() ? Map.of() : find(allOf(List.of(scope,
				Criteria.where("_id").in(bestIds.stream().filter(ObjectId::isValid).toList()))),
				Sort.by(Sort.Direction.ASC, "_id"), 24).stream()
				.collect(Collectors.toMap(ProductDocument::getId, p -> p));
		List<ProductDocument> bestDocs = new ArrayList<>();
		for (String id : bestIds) {
			if (byId.containsKey(id) && bestDocs.size() < 8) {
				bestDocs.add(byId.get(id));
			}
		}
		List<PublicProduct> best = publics(bestDocs, visible);
		if (best.isEmpty()) {
			best = featured;
		}
		return new HomeData(featured, fresh, best, categoriesWith(visible, countsPerCategory(store.getId(), visible, null)));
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

	/** Maps products for the shopper; the images' library entries are read in one query for the whole list. */
	private List<PublicProduct> publics(List<ProductDocument> docs, Map<String, CategoryDocument> visible) {
		List<String> assetIds = docs.stream().flatMap(p -> p.getImages().stream()).map(ProductDocument.Image::getAssetId)
				.filter(id -> id != null && ObjectId.isValid(id)).distinct().toList();
		Map<String, MediaAssetDocument> library = new HashMap<>();
		if (!assetIds.isEmpty()) {
			assets.findAllById(assetIds).forEach(a -> library.put(a.getId(), a));
		}
		return docs.stream().map(p -> publicProduct(p, visible, library)).toList();
	}

	private PublicImage publicImage(ProductDocument.Image i, Map<String, MediaAssetDocument> library) {
		MediaAssetDocument a = i.getAssetId() == null ? null : library.get(i.getAssetId());
		if (a == null) {
			return new PublicImage(media.absolute(i.getUrl()), i.getArt(), i.getAlt(), null, null, null, null, null);
		}
		String srcset = media.sizes(a).stream().map(v -> v.url() + " " + v.w() + "w")
				.collect(Collectors.joining(", "));
		return new PublicImage(media.absolute(i.getUrl()), i.getArt(), i.getAlt(), a.getWidth() > 0 ? a.getWidth() : null,
				a.getHeight() > 0 ? a.getHeight() : null, srcset.isEmpty() ? null : srcset, a.getPlaceholder(),
				a.getDominant());
	}

	private PublicProduct publicProduct(ProductDocument p, Map<String, CategoryDocument> visible,
			Map<String, MediaAssetDocument> library) {
		CategoryDocument c = visible.get(p.getCategoryId());
		return new PublicProduct(p.getId(), p.getSlug(), p.getTitle(), p.getDescription(), p.getPrice(),
				p.getCompareAtPrice(), p.getStock(), stockState(p), p.getSku(), p.getCategoryId(),
				c == null ? null : new CategoryRef(c.getSlug(), c.getName()),
				p.getImages().stream().map(i -> publicImage(i, library)).toList(),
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
