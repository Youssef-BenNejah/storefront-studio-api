package com.attia.advanced_auth_api.catalog;

import com.attia.advanced_auth_api.catalog.CatalogDtos.Availability;
import com.attia.advanced_auth_api.catalog.CatalogDtos.BulkFailure;
import com.attia.advanced_auth_api.catalog.CatalogDtos.BulkRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.BulkResult;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ImageDto;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ImageView;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductFilter;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.ProductView;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockMovementView;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.StockResult;
import com.attia.advanced_auth_api.catalog.CatalogDtos.VariantDto;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.media.MediaAssetDocument;
import com.attia.advanced_auth_api.media.MediaAssetRepository;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.service.AuditService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.ComparisonOperators;
import org.springframework.data.mongodb.core.query.Collation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** M-01 … M-16 (BACKEND-API.md section 5.M). Callers have already checked store membership and role. */
@Service
public class ProductService {
	public static final Set<String> SORT_FIELDS = Set.of("title", "price", "stock", "sku", "status", "createdAt",
			"updatedAt");
	public static final int DEFAULT_LOW_STOCK = 5;
	private static final BigDecimal MAX_PRICE = new BigDecimal("9999999.99");
	private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
	private static final Pattern SKU = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._/-]{0,63}$");
	private static final Set<String> STATUSES = Set.of("active", "draft", "archived");
	private static final int MAX_BULK = 100;

	private final ProductRepository products;
	private final CategoryRepository categories;
	private final StockMovementRepository movements;
	private final MediaAssetRepository assets;
	private final MediaService media;
	private final MongoTemplate mongo;
	private final AuditService audit;
	private final ObjectMapper mapper;

	private com.attia.advanced_auth_api.webhook.WebhookService webhooks;

	/** Outbound webhooks (R-30); optional so the service also works without the webhook module. */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	void setWebhooks(com.attia.advanced_auth_api.webhook.WebhookService webhooks) {
		this.webhooks = webhooks;
	}

	private void emit(String storeId, String type, java.util.Map<String, Object> data) {
		if (webhooks != null) {
			webhooks.emit(storeId, type, data);
		}
	}

	public ProductService(ProductRepository products, CategoryRepository categories,
			StockMovementRepository movements, MediaAssetRepository assets, MediaService media,
			MongoTemplate mongo, AuditService audit, ObjectMapper mapper) {
		this.products = products;
		this.categories = categories;
		this.movements = movements;
		this.assets = assets;
		this.media = media;
		this.mongo = mongo;
		this.audit = audit;
		this.mapper = mapper;
	}

	// ------------------------------------------------------------------ reads

	public Page<ProductView> list(String storeId, ProductFilter filter, Pageable pageable) {
		Query query = filterQuery(storeId, filter);
		long total = mongo.count(query, ProductDocument.class);
		Sort sort = pageable.getSort().isSorted() ? pageable.getSort() : Sort.by(Sort.Direction.DESC, "createdAt");
		Query paged = Query.of(query).with(PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
				sort.and(Sort.by(Sort.Direction.ASC, "id"))));
		if (sort.stream().anyMatch(o -> o.getProperty().equals("title"))) {
			paged.collation(Collation.of("en").strength(2));
		}
		List<ProductView> rows = mongo.find(paged, ProductDocument.class).stream().map(this::view).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public List<ProductDocument> listAll(String storeId, ProductFilter filter, int limit) {
		return mongo.find(Query.of(filterQuery(storeId, filter)).with(Sort.by(Sort.Direction.ASC, "title"))
				.limit(limit), ProductDocument.class);
	}

	private Query filterQuery(String storeId, ProductFilter f) {
		List<Criteria> all = new ArrayList<>();
		all.add(Criteria.where("storeId").is(storeId));
		all.add(Criteria.where("deletedAt").is(null));
		if (f.status() != null && !f.status().isBlank()) {
			all.add(Criteria.where("status").in((Object[]) f.status().split(",")));
		}
		if (f.categoryId() != null && !f.categoryId().isBlank()) {
			all.add(Criteria.where("categoryId").is(f.categoryId()));
		}
		if (f.tag() != null && !f.tag().isBlank()) {
			all.add(Criteria.where("tags").is(f.tag().trim().toLowerCase(Locale.ROOT)));
		}
		if (f.minPrice() != null) {
			all.add(Criteria.where("price").gte(f.minPrice()));
		}
		if (f.maxPrice() != null) {
			all.add(Criteria.where("price").lte(f.maxPrice()));
		}
		if (f.q() != null && !f.q().isBlank()) {
			Pattern pattern = Pattern.compile(Pattern.quote(f.q().trim()), Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("title").regex(pattern),
					Criteria.where("sku").regex(pattern), Criteria.where("tags").regex(pattern)));
		}
		if (f.stock() != null && !f.stock().isBlank()) {
			switch (f.stock()) {
				case "out" -> all.add(Criteria.where("stock").is(0));
				case "in" -> all.add(Criteria.where("stock").gt(0));
				case "low" -> {
					all.add(Criteria.where("stock").gt(0));
					all.add(new Criteria().orOperator(
							new Criteria().andOperator(Criteria.where("lowStockThreshold").is(null),
									Criteria.where("stock").lte(DEFAULT_LOW_STOCK)),
							new Criteria().andOperator(Criteria.where("lowStockThreshold").ne(null),
									Criteria.expr(ComparisonOperators.valueOf("stock")
											.lessThanEqualTo("lowStockThreshold")))));
				}
				default -> throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
						"stock must be out, low or in");
			}
		}
		return new Query(new Criteria().andOperator(all));
	}

	public ProductDocument get(String storeId, String idOrSlug) {
		if (idOrSlug != null && ObjectId.isValid(idOrSlug)) {
			Optional<ProductDocument> byId = products.findByStoreIdAndIdAndDeletedAtIsNull(storeId, idOrSlug);
			if (byId.isPresent()) {
				return byId.get();
			}
		}
		return products.findByStoreIdAndSlugAndDeletedAtIsNull(storeId, idOrSlug == null ? "" : idOrSlug)
				.orElseThrow(ProductService::notFound);
	}

	public List<String> tags(String storeId) {
		return mongo.findDistinct(new Query(Criteria.where("storeId").is(storeId).and("deletedAt").is(null)), "tags",
				ProductDocument.class, String.class).stream().sorted().toList();
	}

	public Availability slugAvailable(String storeId, String slug, String excludeId) {
		String value = slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
		if (!SLUG.matcher(value).matches() || value.length() > 80) {
			return new Availability(false, value);
		}
		return new Availability(products.findByStoreIdAndSlugAndDeletedAtIsNull(storeId, value)
				.map(p -> p.getId().equals(excludeId)).orElse(true), value);
	}

	public Availability skuAvailable(String storeId, String sku, String excludeId) {
		String value = sku == null ? "" : sku.trim();
		if (!SKU.matcher(value).matches()) {
			return new Availability(false, value);
		}
		return new Availability(products.findByStoreIdAndSkuAndDeletedAtIsNull(storeId, value)
				.map(p -> p.getId().equals(excludeId)).orElse(true), value);
	}

	public Page<StockMovementView> stockHistory(String storeId, String productId, Pageable pageable) {
		ProductDocument product = get(storeId, productId);
		return movements.findByStoreIdAndProductId(storeId, product.getId(),
				PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "at")))
				.map(m -> new StockMovementView(m.getId(), m.getBefore(), m.getAfter(), m.getDelta(), m.getReason(),
						m.getActorId(), m.getAt()));
	}

	// ------------------------------------------------------------------ writes

	public ProductDocument create(String storeId, String userId, ProductRequest request, String ip, String agent) {
		ProductDocument product = new ProductDocument();
		product.setStoreId(storeId);
		apply(storeId, product, request);
		ProductDocument saved = saveUnique(product);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.PRODUCT_CREATED, ip, agent);
		emit(storeId, "product.created", java.util.Map.of("productId", saved.getId(), "slug", String.valueOf(saved
				.getSlug())));
		return saved;
	}

	public ProductDocument replace(String storeId, String userId, String productId, ProductRequest request,
			String ifMatch, String ip, String agent) {
		ProductDocument product = get(storeId, productId);
		checkVersion(product, ifMatch);
		apply(storeId, product, request);
		ProductDocument saved = saveUnique(product);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.PRODUCT_UPDATED, ip, agent);
		emit(storeId, "product.updated", java.util.Map.of("productId", saved.getId()));
		return saved;
	}

	/** Partial update: only the fields present in {@code patch} change; an explicit {@code null} clears one. */
	public ProductDocument patch(String storeId, String userId, String productId, JsonNode patch, String ifMatch,
			String ip, String agent) {
		ProductDocument product = get(storeId, productId);
		checkVersion(product, ifMatch);
		ProductRequest merged = toRequest(product);
		try {
			mapper.readerForUpdating(merged).readValue(patch);
		} catch (IOException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Malformed request");
		}
		apply(storeId, product, merged);
		ProductDocument saved = saveUnique(product);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.PRODUCT_UPDATED, ip, agent);
		emit(storeId, "product.updated", java.util.Map.of("productId", saved.getId()));
		return saved;
	}

	/** Replaces the gallery (M-12): {@code [{ assetId, alt, position }]}. */
	public ProductDocument replaceImages(String storeId, String userId, String productId, List<ImageDto> images,
			String ip, String agent) {
		ProductDocument product = get(storeId, productId);
		ProductRequest request = toRequest(product);
		request.setImages(images == null ? new ArrayList<>() : new ArrayList<>(images));
		apply(storeId, product, request);
		ProductDocument saved = products.save(product);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.PRODUCT_UPDATED, ip, agent);
		return saved;
	}

	public void delete(String storeId, String userId, String productId, boolean hard, String ip, String agent) {
		ProductDocument product = get(storeId, productId);
		if (hard) {
			boolean ordered = mongo.exists(new Query(Criteria.where("storeId").is(storeId)
					.and("lines.productId").is(product.getId())), "orders");
			if (ordered) {
				throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
						"This product was ordered and can only be soft-deleted");
			}
			products.delete(product);
		} else {
			softDelete(product);
		}
		audit.logStore(userId, storeId, product.getId(), AuditAction.PRODUCT_DELETED, ip, agent);
		emit(storeId, "product.deleted", java.util.Map.of("productId", product.getId()));
	}

	/** Frees the slug and sku for re-use while keeping the row (orders keep their own line snapshot). */
	private void softDelete(ProductDocument product) {
		String tail = "~del~" + product.getId().substring(product.getId().length() - 6);
		product.setSlug(truncate(product.getSlug(), 60) + tail);
		product.setSku(truncate(product.getSku(), 40) + tail);
		product.setDeletedAt(Instant.now());
		products.save(product);
	}

	public ProductDocument duplicate(String storeId, String userId, String productId, String ip, String agent) {
		ProductDocument source = get(storeId, productId);
		ProductDocument copy = new ProductDocument();
		copy.setStoreId(storeId);
		copy.setTitle(truncate(source.getTitle(), 112) + " (copy)");
		copy.setSlug(freeValue(truncate(source.getSlug(), 70) + "-copy", "-",
				c -> products.findByStoreIdAndSlugAndDeletedAtIsNull(storeId, c).isPresent()));
		copy.setSku(freeValue(truncate(source.getSku(), 56) + "-copy", "-",
				c -> products.findByStoreIdAndSkuAndDeletedAtIsNull(storeId, c).isPresent()));
		copy.setDescription(source.getDescription());
		copy.setPrice(source.getPrice());
		copy.setCompareAtPrice(source.getCompareAtPrice());
		copy.setStock(source.getStock());
		copy.setCategoryId(source.getCategoryId());
		copy.setImages(new ArrayList<>(source.getImages()));
		copy.setTags(new ArrayList<>(source.getTags()));
		copy.setVariants(new ArrayList<>(source.getVariants()));
		copy.setStatus("draft");
		copy.setSeoTitle(source.getSeoTitle());
		copy.setSeoDescription(source.getSeoDescription());
		copy.setLowStockThreshold(source.getLowStockThreshold());
		ProductDocument saved = saveUnique(copy);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.PRODUCT_CREATED, ip, agent);
		return saved;
	}

	/** {@code base}, then {@code base-2}, {@code base-3} … until {@code taken} says the value is free. */
	private static String freeValue(String base, String joiner, Predicate<String> taken) {
		String candidate = base;
		for (int n = 2; taken.test(candidate); n++) {
			candidate = base + joiner + n;
		}
		return candidate;
	}

	public StockResult adjustStock(String storeId, String userId, String productId, StockRequest request) {
		Issues issues = new Issues();
		if ((request.getDelta() == null) == (request.getSet() == null)) {
			issues.add("delta", "send exactly one of delta or set");
		}
		if (request.getSet() != null && (request.getSet() < 0 || request.getSet() > 1_000_000)) {
			issues.add("set", "must be between 0 and 1000000");
		}
		if (request.getDelta() != null && Math.abs((long) request.getDelta()) > 1_000_000) {
			issues.add("delta", "must be between -1000000 and 1000000");
		}
		String reason = request.getReason() == null ? "" : request.getReason().trim();
		if (reason.length() > 200) {
			issues.add("reason", "at most 200 characters");
		}
		issues.throwIfAny();
		ProductDocument product = get(storeId, productId);
		Criteria match = Criteria.where("_id").is(new ObjectId(product.getId())).and("storeId").is(storeId)
				.and("deletedAt").is(null);
		Update update = new Update().set("updatedAt", Instant.now());
		if (request.getDelta() != null) {
			if (request.getDelta() < 0) {
				match = match.and("stock").gte(-request.getDelta());
			}
			update.inc("stock", request.getDelta());
		} else {
			update.set("stock", request.getSet());
		}
		ProductDocument before = mongo.findAndModify(new Query(match), update,
				FindAndModifyOptions.options().returnNew(false), ProductDocument.class);
		if (before == null) {
			throw new Issues().add("delta", "the stock cannot go below zero").asException();
		}
		int after = request.getDelta() != null ? before.getStock() + request.getDelta() : request.getSet();
		movements.save(StockMovementDocument.builder().storeId(storeId).productId(product.getId())
				.before(before.getStock()).after(after).delta(after - before.getStock())
				.reason(reason.isEmpty() ? "manual adjustment" : reason).actorId(userId).at(Instant.now()).build());
		return new StockResult(product.getId(), before.getStock(), after, after - before.getStock());
	}

	// ------------------------------------------------------------------ bulk

	public BulkResult bulk(String storeId, String userId, BulkRequest request, String ip, String agent) {
		Issues issues = new Issues();
		List<String> ids = request.getIds() == null ? List.of() : request.getIds().stream().distinct().toList();
		if (ids.isEmpty() || ids.size() > MAX_BULK) {
			issues.add("ids", "send between 1 and " + MAX_BULK + " ids");
		}
		String action = request.getAction() == null ? "" : request.getAction();
		if (!Set.of("publish", "unpublish", "delete", "set-category", "add-tag", "remove-tag", "price-adjust",
				"set-stock").contains(action)) {
			issues.add("action", "unknown action");
		}
		JsonNode payload = request.getPayload() == null ? mapper.createObjectNode() : request.getPayload();
		issues.throwIfAny();
		validateBulkPayload(storeId, action, payload);
		List<String> done = new ArrayList<>();
		List<BulkFailure> failed = new ArrayList<>();
		for (String id : ids) {
			try {
				applyBulk(storeId, userId, id, action, payload, ip, agent);
				done.add(id);
			} catch (ApiException ex) {
				failed.add(new BulkFailure(id, ex.getCode(), ex.getReason()));
			}
		}
		return new BulkResult(action, done, failed);
	}

	private void validateBulkPayload(String storeId, String action, JsonNode p) {
		Issues issues = new Issues();
		switch (action) {
			case "set-category" -> {
				String id = p.path("categoryId").asText("");
				if (!ObjectId.isValid(id) || categories.findByStoreIdAndId(storeId, id).isEmpty()) {
					issues.add("payload.categoryId", "category not found");
				}
			}
			case "add-tag", "remove-tag" -> {
				String tag = p.path("tag").asText("").trim();
				if (tag.isEmpty() || tag.length() > 30) {
					issues.add("payload.tag", "1 to 30 characters");
				}
			}
			case "price-adjust" -> {
				if (!Set.of("percent", "amount").contains(p.path("mode").asText(""))) {
					issues.add("payload.mode", "percent or amount");
				}
				if (!p.path("value").isNumber()) {
					issues.add("payload.value", "a number is required");
				}
			}
			case "set-stock" -> {
				if (!p.path("stock").isInt() || p.path("stock").asInt() < 0 || p.path("stock").asInt() > 1_000_000) {
					issues.add("payload.stock", "an integer between 0 and 1000000");
				}
			}
			default -> {
				// publish, unpublish and delete take no payload
			}
		}
		issues.throwIfAny();
	}

	private void applyBulk(String storeId, String userId, String id, String action, JsonNode p, String ip,
			String agent) {
		ProductDocument product = get(storeId, id);
		switch (action) {
			case "delete" -> {
				softDelete(product);
				audit.logStore(userId, storeId, id, AuditAction.PRODUCT_DELETED, ip, agent);
				return;
			}
			case "publish" -> product.setStatus("active");
			case "unpublish" -> product.setStatus("draft");
			case "set-category" -> product.setCategoryId(p.path("categoryId").asText());
			case "add-tag" -> {
				String tag = p.path("tag").asText().trim().toLowerCase(Locale.ROOT);
				List<String> tags = new ArrayList<>(product.getTags());
				if (!tags.contains(tag)) {
					if (tags.size() >= 20) {
						throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
								"A product can have at most 20 tags");
					}
					tags.add(tag);
				}
				product.setTags(tags);
			}
			case "remove-tag" -> {
				String tag = p.path("tag").asText().trim().toLowerCase(Locale.ROOT);
				product.setTags(new ArrayList<>(product.getTags().stream().filter(t -> !t.equals(tag)).toList()));
			}
			case "price-adjust" -> adjustPrice(product, p);
			default -> product.setStock(p.path("stock").asInt());
		}
		products.save(product);
		audit.logStore(userId, storeId, id, AuditAction.PRODUCT_UPDATED, ip, agent);
	}

	private static void adjustPrice(ProductDocument product, JsonNode p) {
		BigDecimal value = p.path("value").decimalValue();
		BigDecimal next = "percent".equals(p.path("mode").asText())
				? product.getPrice().multiply(BigDecimal.ONE.add(value.movePointLeft(2)))
				: product.getPrice().add(value);
		next = next.setScale(2, RoundingMode.HALF_UP);
		if (next.signum() < 0 || next.compareTo(MAX_PRICE) > 0) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"The new price would be " + next.toPlainString());
		}
		product.setPrice(next);
		if (product.getCompareAtPrice() != null && product.getCompareAtPrice().compareTo(next) <= 0) {
			product.setCompareAtPrice(null);
		}
	}

	// ------------------------------------------------------------------ validation and mapping

	/** Validates {@code r} and copies it onto {@code p}; generates the slug and variant ids when they are absent. */
	private void apply(String storeId, ProductDocument p, ProductRequest r) {
		Issues issues = new Issues();
		String title = r.getTitle() == null ? "" : r.getTitle().trim();
		if (title.length() < 2 || title.length() > 120) {
			issues.add("title", "must be between 2 and 120 characters");
		}
		String description = r.getDescription() == null ? "" : r.getDescription().trim();
		if (description.length() > 5000) {
			issues.add("description", "at most 5000 characters");
		}
		BigDecimal price = r.getPrice();
		if (price == null || price.signum() < 0 || price.compareTo(MAX_PRICE) > 0) {
			issues.add("price", "must be between 0 and 9999999.99");
		} else {
			price = price.setScale(2, RoundingMode.HALF_UP);
		}
		BigDecimal compareAt = r.getCompareAtPrice();
		if (compareAt != null) {
			compareAt = compareAt.setScale(2, RoundingMode.HALF_UP);
			if (price != null && compareAt.compareTo(price) <= 0) {
				issues.add("compareAtPrice", "must be greater than the price");
			}
		}
		if (r.getStock() == null || r.getStock() < 0 || r.getStock() > 1_000_000) {
			issues.add("stock", "must be a whole number between 0 and 1000000");
		}
		String sku = r.getSku() == null ? "" : r.getSku().trim();
		if (!SKU.matcher(sku).matches()) {
			issues.add("sku", "1 to 64 letters, digits, dot, dash, underscore or slash");
		}
		String status = r.getStatus() == null ? "active" : r.getStatus();
		if (!STATUSES.contains(status)) {
			issues.add("status", "must be active, draft or archived");
		}
		if (r.getCategoryId() == null || !ObjectId.isValid(r.getCategoryId())
				|| categories.findByStoreIdAndId(storeId, r.getCategoryId()).isEmpty()) {
			issues.add("categoryId", "category not found");
		}
		if (r.getSeoTitle() != null && r.getSeoTitle().length() > 120) {
			issues.add("seoTitle", "at most 120 characters");
		}
		if (r.getSeoDescription() != null && r.getSeoDescription().length() > 320) {
			issues.add("seoDescription", "at most 320 characters");
		}
		if (r.getLowStockThreshold() != null
				&& (r.getLowStockThreshold() < 0 || r.getLowStockThreshold() > 100_000)) {
			issues.add("lowStockThreshold", "must be between 0 and 100000");
		}
		String slug = r.getSlug() == null ? "" : r.getSlug().trim().toLowerCase(Locale.ROOT);
		boolean autoSlug = slug.isEmpty();
		if (!autoSlug && (slug.length() > 80 || !SLUG.matcher(slug).matches())) {
			issues.add("slug", "lowercase letters, digits and single dashes, at most 80 characters");
		}
		List<String> tags = cleanTags(r.getTags(), issues);
		List<ProductDocument.Variant> variants = cleanVariants(r.getVariants(), issues);
		List<ProductDocument.Image> images = cleanImages(storeId, r.getImages(), issues);
		issues.throwIfAny();

		String id = p.getId();
		if (autoSlug) {
			slug = freeValue(slugFromTitle(title), "-", c -> products.findByStoreIdAndSlugAndDeletedAtIsNull(storeId, c)
					.map(o -> !o.getId().equals(id)).orElse(false));
		} else {
			Optional<ProductDocument> clash = products.findByStoreIdAndSlugAndDeletedAtIsNull(storeId, slug);
			if (clash.isPresent() && !clash.get().getId().equals(id)) {
				throw Issues.conflict(ErrorCode.SLUG_TAKEN, "slug", "This slug is already used by another product");
			}
		}
		Optional<ProductDocument> skuClash = products.findByStoreIdAndSkuAndDeletedAtIsNull(storeId, sku);
		if (skuClash.isPresent() && !skuClash.get().getId().equals(id)) {
			throw Issues.conflict(ErrorCode.SKU_TAKEN, "sku", "This SKU is already used by another product");
		}
		p.setTitle(title);
		p.setSlug(slug);
		p.setDescription(description);
		p.setPrice(price);
		p.setCompareAtPrice(compareAt);
		p.setStock(r.getStock());
		p.setSku(sku);
		p.setCategoryId(r.getCategoryId());
		p.setImages(images);
		p.setTags(tags);
		p.setVariants(variants);
		p.setStatus(status);
		p.setSeoTitle(blankToNull(r.getSeoTitle()));
		p.setSeoDescription(blankToNull(r.getSeoDescription()));
		p.setLowStockThreshold(r.getLowStockThreshold());
	}

	private static String slugFromTitle(String title) {
		String slug = CatalogSeeder.slugify(title).replaceAll("[^a-z0-9-]", "").replaceAll("-{2,}", "-")
				.replaceAll("^-|-$", "");
		if (slug.isEmpty()) {
			slug = "product";
		}
		return slug.length() > 70 ? slug.substring(0, 70).replaceAll("-$", "") : slug;
	}

	private List<String> cleanTags(List<String> raw, Issues issues) {
		LinkedHashSet<String> tags = new LinkedHashSet<>();
		for (String tag : raw == null ? List.<String>of() : raw) {
			String clean = tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT);
			if (clean.isEmpty()) {
				continue;
			}
			if (clean.length() > 30) {
				issues.add("tags", "each tag is at most 30 characters");
				break;
			}
			tags.add(clean);
		}
		if (tags.size() > 20) {
			issues.add("tags", "at most 20 tags");
		}
		return new ArrayList<>(tags);
	}

	private List<ProductDocument.Variant> cleanVariants(List<VariantDto> raw, Issues issues) {
		List<ProductDocument.Variant> out = new ArrayList<>();
		List<VariantDto> groups = raw == null ? List.of() : raw;
		if (groups.size() > 3) {
			issues.add("variants", "at most 3 variant groups");
			return out;
		}
		for (int i = 0; i < groups.size(); i++) {
			VariantDto group = groups.get(i);
			String name = group.getName() == null ? "" : group.getName().trim();
			if (name.isEmpty() || name.length() > 40) {
				issues.add("variants[" + i + "].name", "1 to 40 characters");
			}
			List<String> options = new ArrayList<>();
			for (String option : group.getOptions() == null ? List.<String>of() : group.getOptions()) {
				String clean = option == null ? "" : option.trim();
				if (!clean.isEmpty() && !options.contains(clean)) {
					options.add(clean);
				}
			}
			if (options.isEmpty() || options.size() > 20 || options.stream().anyMatch(o -> o.length() > 40)) {
				issues.add("variants[" + i + "].options", "1 to 20 options of at most 40 characters");
			}
			String id = group.getId() == null || group.getId().isBlank() ? CatalogSeeder.slugify(name)
					: group.getId().trim();
			out.add(new ProductDocument.Variant(id.isEmpty() ? "variant-" + (i + 1) : id, name, options));
		}
		return out;
	}

	private List<ProductDocument.Image> cleanImages(String storeId, List<ImageDto> raw, Issues issues) {
		List<ProductDocument.Image> out = new ArrayList<>();
		List<ImageDto> images = raw == null ? List.of() : raw;
		if (images.size() > 10) {
			issues.add("images", "at most 10 images");
			return out;
		}
		for (int i = 0; i < images.size(); i++) {
			ImageDto image = images.get(i);
			String alt = image.getAlt() == null ? null : image.getAlt().trim();
			if (alt != null && alt.length() > 200) {
				issues.add("images[" + i + "].alt", "at most 200 characters");
			}
			String url = blankToNull(image.getUrl());
			String assetId = blankToNull(image.getAssetId());
			if (assetId != null) {
				Optional<MediaAssetDocument> asset = ObjectId.isValid(assetId)
						? assets.findByStoreIdAndId(storeId, assetId) : Optional.empty();
				if (asset.isEmpty()) {
					issues.add("images[" + i + "].assetId", "image not found in this store");
					continue;
				}
				url = asset.get().getUrl();
			} else if (url == null && image.getArt() == null) {
				issues.add("images[" + i + "]", "send an assetId, a url or art");
				continue;
			} else if (url != null && !validUrl(url)) {
				issues.add("images[" + i + "].url", "must be an http(s) url");
				continue;
			}
			out.add(new ProductDocument.Image(assetId, url, image.getArt(), alt, i));
		}
		return out;
	}

	private static boolean validUrl(String url) {
		return url.length() <= 2048 && (url.startsWith("https://") || url.startsWith("http://")
				|| url.startsWith("/media/"));
	}

	private ProductDocument saveUnique(ProductDocument product) {
		try {
			return products.save(product);
		} catch (DuplicateKeyException ex) {
			if (String.valueOf(ex.getMessage()).contains("sku")) {
				throw Issues.conflict(ErrorCode.SKU_TAKEN, "sku", "This SKU is already used by another product");
			}
			throw Issues.conflict(ErrorCode.SLUG_TAKEN, "slug", "This slug is already used by another product");
		}
	}

	public ProductRequest toRequest(ProductDocument p) {
		ProductRequest r = new ProductRequest();
		r.setTitle(p.getTitle());
		r.setSlug(p.getSlug());
		r.setDescription(p.getDescription());
		r.setPrice(p.getPrice());
		r.setCompareAtPrice(p.getCompareAtPrice());
		r.setStock(p.getStock());
		r.setSku(p.getSku());
		r.setCategoryId(p.getCategoryId());
		r.setTags(new ArrayList<>(p.getTags()));
		r.setStatus(p.getStatus());
		r.setSeoTitle(p.getSeoTitle());
		r.setSeoDescription(p.getSeoDescription());
		r.setLowStockThreshold(p.getLowStockThreshold());
		r.setImages(p.getImages().stream().map(i -> {
			ImageDto dto = new ImageDto();
			dto.setAssetId(i.getAssetId());
			dto.setUrl(i.getUrl());
			dto.setArt(i.getArt());
			dto.setAlt(i.getAlt());
			dto.setPosition(i.getPosition());
			return dto;
		}).collect(Collectors.toCollection(ArrayList::new)));
		r.setVariants(p.getVariants().stream().map(ProductService::variantDto)
				.collect(Collectors.toCollection(ArrayList::new)));
		return r;
	}

	private static VariantDto variantDto(ProductDocument.Variant v) {
		VariantDto dto = new VariantDto();
		dto.setId(v.getId());
		dto.setName(v.getName());
		dto.setOptions(new ArrayList<>(v.getOptions()));
		return dto;
	}

	public ProductView view(ProductDocument p) {
		return new ProductView(p.getId(), p.getStoreId(), p.getSlug(), p.getTitle(), p.getDescription(), p.getPrice(),
				p.getCompareAtPrice(), p.getStock(), p.getSku(), p.getCategoryId(),
				p.getImages().stream().map(i -> new ImageView(i.getAssetId(), media.absolute(i.getUrl()), i.getArt(),
						i.getAlt(), i.getPosition())).toList(),
				p.getTags(), p.getRating(), p.getReviewCount(),
				p.getVariants().stream().map(ProductService::variantDto).toList(), p.getStatus(), p.getSeoTitle(),
				p.getSeoDescription(), p.getLowStockThreshold(), p.getCreatedAt(), p.getUpdatedAt());
	}

	/** The ETag of a product: its last-modified time, quoted. */
	public static String etag(ProductDocument p) {
		return "\"" + (p.getUpdatedAt() == null ? 0 : p.getUpdatedAt().toEpochMilli()) + "\"";
	}

	private static void checkVersion(ProductDocument product, String ifMatch) {
		if (ifMatch != null && !ifMatch.isBlank() && !"*".equals(ifMatch.trim())
				&& !ifMatch.trim().equals(etag(product))) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.STALE_VERSION,
					"The product changed since you loaded it; reload and try again");
		}
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	private static String truncate(String value, int max) {
		return value == null ? "" : value.length() <= max ? value : value.substring(0, max);
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Product not found");
	}
}
