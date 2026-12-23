package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.domain.DomainService;
import com.attia.advanced_auth_api.provisioning.ProvisioningService;
import com.attia.advanced_auth_api.util.PasswordRules;
import com.attia.advanced_auth_api.catalog.CatalogSeeder;
import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.CategoryRepository;
import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.DiscountRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductRepository;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.design.DesignValidator;
import com.attia.advanced_auth_api.design.LogoGenerator;
import com.attia.advanced_auth_api.design.UniquenessEngine;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreAccessService.StoreAccess;
import com.attia.advanced_auth_api.store.StoreDtos.Counts;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreResult;
import com.attia.advanced_auth_api.store.StoreDtos.CreatedStore;
import com.attia.advanced_auth_api.store.StoreDtos.DeleteStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.DomainView;
import com.attia.advanced_auth_api.store.StoreDtos.OtherDesign;
import com.attia.advanced_auth_api.store.StoreDtos.PatchIdentityRequest;
import com.attia.advanced_auth_api.store.StoreDtos.PatchLocaleRequest;
import com.attia.advanced_auth_api.store.StoreDtos.SlugAvailability;
import com.attia.advanced_auth_api.store.StoreDtos.StoreSummary;
import com.attia.advanced_auth_api.store.StoreDtos.StoreView;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Stores, memberships and their seeded catalog (BACKEND-API.md F-01 … F-10). */
@Service
public class StoreService {
	private static final Set<Integer> PRODUCT_COUNTS = Set.of(0, 8, 16, 24);
	private static final Set<String> LOGO_MODES = Set.of("upload", "generated-monogram", "generated-wordmark");
	private static final Set<String> DOMAIN_MODES = Set.of("bought-elsewhere", "bought-through-platform");
	private static final Set<String> CHECKOUT_STYLES = Set.of("one-page", "three-step");
	private static final Set<String> DISCOUNT_TYPES = Set.of("percentage", "fixed", "shipping");
	private static final Set<String> SOCIAL_KEYS = Set.of("instagram", "facebook", "tiktok", "whatsapp");
	private static final Set<String> LEGAL_KEYS = Set.of("about", "contact", "shipping", "returns", "privacy",
			"terms", "faq");
	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
	private static final Pattern PHONE = Pattern.compile("^[0-9 +()\\-]{6,20}$");
	private static final Pattern DISCOUNT_CODE = Pattern.compile("^[A-Z0-9_-]{3,24}$");
	private static final int MAX_LOGO_CHARS = 1_500_000;
	private static final String CREATE_SCOPE = "stores:create";

	private final StoreRepository stores;
	private final StoreMemberRepository members;
	private final StoreDesignRepository designs;
	private final CategoryRepository categories;
	private final ProductRepository products;
	private final DiscountRepository discounts;
	private final IdempotencyRepository idempotency;
	private final StoreAccessService access;
	private final DomainValidator domainValidator;
	private final DesignValidator designValidator;
	private final UniquenessEngine uniqueness;
	private final CatalogSeeder seeder;
	private final ReferenceData reference;
	private final AuditService audit;
	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final MongoTemplate mongo;
	private final ProvisioningService provisioning;
	private final AppProperties app;
	private final ObjectMapper mapper = new ObjectMapper();

	public StoreService(StoreRepository stores, StoreMemberRepository members, StoreDesignRepository designs,
			CategoryRepository categories, ProductRepository products, DiscountRepository discounts,
			IdempotencyRepository idempotency, StoreAccessService access, DomainValidator domainValidator,
			DesignValidator designValidator, UniquenessEngine uniqueness, CatalogSeeder seeder,
			ReferenceData reference, AuditService audit, UserRepository users, PasswordEncoder passwordEncoder,
			MongoTemplate mongo, ProvisioningService provisioning, AppProperties app) {
		this.stores = stores;
		this.members = members;
		this.designs = designs;
		this.categories = categories;
		this.products = products;
		this.discounts = discounts;
		this.idempotency = idempotency;
		this.access = access;
		this.domainValidator = domainValidator;
		this.designValidator = designValidator;
		this.uniqueness = uniqueness;
		this.seeder = seeder;
		this.reference = reference;
		this.audit = audit;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.mongo = mongo;
		this.provisioning = provisioning;
		this.app = app;
	}

	/** Outcome of a create call; {@code replayed} is true when an Idempotency-Key matched an earlier request. */
	public record Created(CreateStoreResult result, boolean replayed) {
	}

	// ------------------------------------------------------------------ F-01 create

	public Created create(String userId, CreateStoreRequest request, String idempotencyKey, String ip,
			String userAgent, boolean instantRequested) {
		if (request == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Request body is required");
		}
		String requestHash = hash(request);
		if (idempotencyKey != null) {
			Optional<IdempotencyRecord> previous = idempotency.findByUserIdAndKeyAndScope(userId, idempotencyKey,
					CREATE_SCOPE);
			if (previous.isPresent()) {
				return replay(previous.get(), requestHash);
			}
		}
		// X-Provisioning-Mode: instant (demo features only) keeps the pre-phase-5 "live at once" behaviour
		boolean instant = instantRequested && app.isDemoFeatures();
		StoreDocument store = createStore(userId, request, ip, userAgent, true,
				instant ? StoreDocument.LIVE : StoreDocument.PROVISIONING);
		provisioning.start(store, userId, adminOptions(request.getAdmin()), instant, ip, userAgent);
		if (idempotencyKey != null) {
			try {
				idempotency.save(IdempotencyRecord.builder().userId(userId).key(idempotencyKey)
						.scope(CREATE_SCOPE).requestHash(requestHash).resourceId(store.getId())
						.createdAt(Instant.now()).build());
			} catch (DuplicateKeyException ex) {
				// a concurrent request with the same key won; our store is valid, keep it
			}
		}
		return new Created(toCreateResult(store), false);
	}

	private Created replay(IdempotencyRecord previous, String requestHash) {
		if (!previous.getRequestHash().equals(requestHash)) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.IDEMPOTENCY_KEY_REUSED,
					"This Idempotency-Key was already used with a different request body");
		}
		StoreDocument store = stores.findById(previous.getResourceId()).orElseThrow(() -> new ApiException(
				HttpStatus.GONE, ErrorCode.GONE, "The store created by this request no longer exists"));
		return new Created(toCreateResult(store), true);
	}

	private CreateStoreResult toCreateResult(StoreDocument store) {
		String jobId = store.getProvisioning() == null ? null : store.getProvisioning().getJobId();
		return new CreateStoreResult(new CreatedStore(store.getId(), store.getSlug(), store.getStatus()), jobId);
	}

	/**
	 * Validates and persists a store with its OWNER membership, design v1, discounts and seeded catalog. Also used
	 * by the demo seed (with {@code checkContrast=false} to mirror the fixed frontend designs).
	 */
	public StoreDocument createStore(String userId, CreateStoreRequest request, String ip, String userAgent,
			boolean checkContrast) {
		return createStore(userId, request, ip, userAgent, checkContrast, StoreDocument.LIVE);
	}

	private StoreDocument createStore(String userId, CreateStoreRequest request, String ip, String userAgent,
			boolean checkContrast, String initialStatus) {
		List<FieldIssue> errors = new ArrayList<>();
		if (request.getIdentity() == null) {
			errors.add(new FieldIssue("identity", "is required"));
		}
		if (request.getDomain() == null) {
			errors.add(new FieldIssue("domain", "is required"));
		}
		if (request.getDesign() == null) {
			errors.add(new FieldIssue("design", "is required"));
		}
		if (request.getProductCount() == null || !PRODUCT_COUNTS.contains(request.getProductCount())) {
			errors.add(new FieldIssue("productCount", "must be one of 0, 8, 16, 24"));
		}
		if (!errors.isEmpty()) {
			throw validation(errors);
		}
		StoreDocument.Identity identity = buildIdentity(request.getIdentity(), errors);
		DomainResolution domain = resolveDomain(request.getDomain(), errors);
		StoreDocument.Settings settings = buildSettings(request.getSettings(), identity.getEmail(), errors);
		List<DiscountDocument> discountDocs = buildDiscounts(request.getSettings(), errors);
		errors.addAll(designValidator.validate(request.getDesign()).errors());
		validateAdmin(request.getAdmin(), errors);
		if (!errors.isEmpty()) {
			throw validation(errors);
		}
		DesignConfig design = request.getDesign();
		if (checkContrast) {
			List<FieldIssue> contrast = designValidator.contrastFailures(design.getPalette());
			if (!contrast.isEmpty()) {
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.CONTRAST_FAILED,
						"The palette fails the AA contrast check", contrast);
			}
		}
		if (stores.existsByDomainKey(domain.name())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.DOMAIN_TAKEN,
					"This domain is already connected to another store");
		}
		if (identity.getLogoDataUrl() == null || identity.getLogoDataUrl().isBlank()) {
			identity.setLogoDataUrl(LogoGenerator.forName(identity.getName(), design));
		}
		int score = uniqueness.computeUniqueness(design,
				designsOfUser(userId, null).stream().map(OtherDesign::design).toList());
		StoreDocument store = StoreDocument.builder()
				.ownerId(userId)
				.createdBy(userId)
				.status(initialStatus)
				.identity(identity)
				.domain(new StoreDocument.Domain(domain.name(), domain.mode(), domain.registrar(), "pending",
						"pending", null, null, DomainService.newToken()))
				.domainKey(domain.name())
				.settings(settings)
				.publishedDesignVersion(1)
				.uniquenessScore(score)
				.build();
		saveWithUniqueSlug(store);
		try {
			members.save(StoreMemberDocument.builder().storeId(store.getId()).userId(userId)
					.role(StoreRole.OWNER).status(StoreMemberDocument.ACTIVE).build());
			designs.save(StoreDesignDocument.builder().storeId(store.getId()).version(1)
					.state(StoreDesignDocument.PUBLISHED).config(design).uniquenessScore(score)
					.publishedAt(Instant.now()).publishedBy(userId).note("Created from the wizard").build());
			seedCatalog(store, request, design);
			for (DiscountDocument discount : discountDocs) {
				discount.setStoreId(store.getId());
			}
			discounts.saveAll(discountDocs);
		} catch (RuntimeException ex) {
			purge(store.getId());
			throw ex;
		}
		audit.logStore(userId, store.getId(), store.getId(), AuditAction.STORE_CREATED, ip, userAgent);
		return store;
	}

	private void saveWithUniqueSlug(StoreDocument store) {
		String base = CatalogSeeder.slugify(store.getIdentity().getName());
		if (base.isEmpty()) {
			base = "store";
		}
		if (base.length() > 70) {
			base = base.substring(0, 70).replaceAll("-$", "");
		}
		for (int attempt = 1; attempt <= 25; attempt++) {
			String slug = attempt == 1 ? base : base + "-" + attempt;
			if (stores.existsBySlug(slug)) {
				continue;
			}
			store.setSlug(slug);
			try {
				stores.insert(store);
				return;
			} catch (DuplicateKeyException ex) {
				if (String.valueOf(ex.getMessage()).contains("domainKey")) {
					throw new ApiException(HttpStatus.CONFLICT, ErrorCode.DOMAIN_TAKEN,
							"This domain is already connected to another store");
				}
				store.setId(null);
			}
		}
		throw new ApiException(HttpStatus.CONFLICT, ErrorCode.SLUG_TAKEN, "Could not find a free store address");
	}

	private void seedCatalog(StoreDocument store, CreateStoreRequest request, DesignConfig design) {
		StoreDtos.CatalogSeedInput hint = request.getCatalogSeed();
		String type = hint != null && hint.getType() != null && reference.isBusinessType(hint.getType())
				? hint.getType() : store.getIdentity().getBusinessType();
		String language = hint != null && hint.getLanguage() != null
				&& ReferenceData.LANGUAGES.contains(hint.getLanguage())
				? hint.getLanguage() : store.getIdentity().getLanguage();
		long seed = hint != null && hint.getSeed() != null ? hint.getSeed() : design.getSeed();
		List<String> colors = List.of(design.getPalette().getText(), design.getPalette().getPrimary(),
				design.getPalette().getSurfaceAlt());
		CatalogSeeder.Generated generated = seeder.generate(type, language, seed, request.getProductCount(), colors);
		for (CategoryDocument category : generated.categories()) {
			category.setStoreId(store.getId());
		}
		List<CategoryDocument> savedCategories = categories.saveAll(generated.categories());
		List<ProductDocument> productDocs = generated.products();
		for (int i = 0; i < productDocs.size(); i++) {
			productDocs.get(i).setStoreId(store.getId());
			productDocs.get(i).setCategoryId(savedCategories.get(generated.productCategoryIndex().get(i)).getId());
		}
		products.saveAll(productDocs);
	}

	private static final Set<String> ADMIN_MODES = Set.of("generate", "own");

	private void validateAdmin(StoreDtos.AdminInput admin, List<FieldIssue> errors) {
		if (admin == null) {
			return;
		}
		if (admin.getEmail() != null && !admin.getEmail().isBlank() && !EMAIL.matcher(admin.getEmail().trim())
				.matches()) {
			errors.add(new FieldIssue("admin.email", "must be a valid email address"));
		}
		if (admin.getPasswordMode() != null && !ADMIN_MODES.contains(admin.getPasswordMode())) {
			errors.add(new FieldIssue("admin.passwordMode", "must be generate or own"));
		}
		if ("own".equals(admin.getPasswordMode()) && admin.getEmail() != null && !admin.getEmail().isBlank()
				&& (admin.getPassword() == null || !admin.getPassword().matches(PasswordRules.PATTERN))) {
			errors.add(new FieldIssue("admin.password", PasswordRules.MESSAGE));
		}
	}

	/** What the provisioning job needs to create the admin login; the plain password never leaves this method. */
	private Map<String, Object> adminOptions(StoreDtos.AdminInput admin) {
		Map<String, Object> options = new java.util.LinkedHashMap<>();
		if (admin == null || admin.getEmail() == null || admin.getEmail().isBlank()) {
			return options;
		}
		options.put("adminEmail", admin.getEmail().trim().toLowerCase());
		options.put("adminName", admin.getFullName() == null ? "" : admin.getFullName().trim());
		String mode = admin.getPasswordMode() == null ? "generate" : admin.getPasswordMode();
		options.put("adminMode", mode);
		if ("own".equals(mode)) {
			options.put("adminPasswordHash", passwordEncoder.encode(admin.getPassword()));
		}
		return options;
	}

	private void purge(String storeId) {
		Query byStore = Query.query(Criteria.where("storeId").is(storeId));
		mongo.remove(byStore, ProductDocument.class);
		mongo.remove(byStore, CategoryDocument.class);
		mongo.remove(byStore, DiscountDocument.class);
		mongo.remove(byStore, StoreDesignDocument.class);
		mongo.remove(byStore, StoreMemberDocument.class);
		stores.deleteById(storeId);
	}

	// ------------------------------------------------------------------ F-02 list, F-03 get

	public PageResponse<StoreView> list(String userId, String statusFilter, String q, Pageable pageable) {
		Map<String, StoreRole> roles = members.findByUserIdAndStatus(userId, StoreMemberDocument.ACTIVE).stream()
				.collect(Collectors.toMap(StoreMemberDocument::getStoreId, StoreMemberDocument::getRole,
						(a, b) -> a));
		if (roles.isEmpty()) {
			return PageResponse.of(new PageImpl<StoreView>(List.of(), pageable, 0));
		}
		List<String> statuses = statusFilter == null || statusFilter.isBlank() ? List.of()
				: List.of(statusFilter.split(",")).stream().map(String::trim)
						.filter(s -> !s.isEmpty() && !StoreDocument.DELETED.equals(s)).toList();
		List<Criteria> and = new ArrayList<>();
		and.add(Criteria.where("id").in(roles.keySet()));
		and.add(statuses.isEmpty() ? Criteria.where("status").ne(StoreDocument.DELETED)
				: Criteria.where("status").in(statuses));
		if (q != null && !q.isBlank()) {
			String quoted = Pattern.quote(q.trim());
			and.add(new Criteria().orOperator(Criteria.where("identity.name").regex(quoted, "i"),
					Criteria.where("slug").regex(quoted, "i"), Criteria.where("domain.name").regex(quoted, "i")));
		}
		Query query = Query.query(new Criteria().andOperator(and));
		long total = mongo.count(query, StoreDocument.class);
		query.with(pageable.getSort().isSorted() ? mapSort(pageable.getSort())
				: Sort.by(Sort.Direction.DESC, "createdAt")).skip(pageable.getOffset()).limit(pageable.getPageSize());
		List<StoreDocument> found = mongo.find(query, StoreDocument.class);
		Map<String, StoreDesignDocument> published = designs.findByStoreIdInAndState(
				found.stream().map(StoreDocument::getId).toList(), StoreDesignDocument.PUBLISHED).stream()
				.collect(Collectors.toMap(StoreDesignDocument::getStoreId, Function.identity(),
						(a, b) -> a.getVersion() >= b.getVersion() ? a : b));
		List<StoreView> items = found.stream().map(s -> toView(s, roles.get(s.getId()),
				Optional.ofNullable(published.get(s.getId())).map(StoreDesignDocument::getConfig).orElse(null),
				false)).toList();
		return PageResponse.of(new PageImpl<>(items, pageable, total));
	}

	private Sort mapSort(Sort sort) {
		List<Sort.Order> orders = new ArrayList<>();
		for (Sort.Order order : sort) {
			String property = switch (order.getProperty()) {
				case "name" -> "identity.name";
				case "createdAt", "status", "slug" -> order.getProperty();
				default -> throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
						"Unknown sort field: " + order.getProperty());
			};
			orders.add(new Sort.Order(order.getDirection(), property));
		}
		return Sort.by(orders);
	}

	public StoreView get(String storeId, String userId) {
		StoreAccess granted = access.require(storeId, userId, StoreRole.SUPPORT);
		return toView(granted.store(), granted.role(), publishedDesign(granted.store()), true);
	}

	private DesignConfig publishedDesign(StoreDocument store) {
		if (store.getPublishedDesignVersion() == null) {
			return null;
		}
		return designs.findByStoreIdAndVersion(store.getId(), store.getPublishedDesignVersion())
				.map(StoreDesignDocument::getConfig).orElse(null);
	}

	private StoreView toView(StoreDocument s, StoreRole role, DesignConfig design, boolean detail) {
		StoreDocument.Domain d = s.getDomain();
		return new StoreView(s.getId(), s.getSlug(), s.getStatus(), s.getIdentity(),
				new DomainView(d.getName(), d.getMode(), d.getRegistrar(), d.getDnsStatus(), d.getSslStatus(),
						d.getVerifiedAt(), d.getSslIssuedAt()),
				design, s.getPublishedDesignVersion(), detail ? s.getSettings() : null, counts(s.getId()),
				s.getUniquenessScore(), null, role == null ? null : role.name(), s.getCreatedAt(), s.getUpdatedAt(),
				s.getVersion());
	}

	private Counts counts(String storeId) {
		long orderCount = mongo.count(Query.query(Criteria.where("storeId").is(storeId)), "orders");
		return new Counts(products.countByStoreIdAndDeletedAtIsNull(storeId), orderCount);
	}

	// ------------------------------------------------------------------ F-04 patch, F-05 locale

	public StoreView patchIdentity(String storeId, String userId, PatchIdentityRequest patch, Long ifMatch,
			String ip, String userAgent) {
		StoreAccess granted = access.require(storeId, userId, StoreRole.MANAGER);
		StoreDocument store = granted.store();
		checkVersion(store, ifMatch);
		StoreDocument.Identity identity = store.getIdentity();
		if (patch.getName() != null) {
			identity.setName(patch.getName());
		}
		if (patch.getSlogan() != null) {
			identity.setSlogan(patch.getSlogan());
		}
		if (patch.getDescription() != null) {
			identity.setDescription(patch.getDescription());
		}
		if (patch.getLogoDataUrl() != null) {
			identity.setLogoDataUrl(patch.getLogoDataUrl());
		}
		if (patch.getLogoMode() != null) {
			identity.setLogoMode(patch.getLogoMode());
		}
		if (patch.getEmail() != null) {
			identity.setEmail(patch.getEmail());
		}
		if (patch.getPhone() != null) {
			identity.setPhone(patch.getPhone());
		}
		if (patch.getSocials() != null) {
			identity.setSocials(new HashMap<>(patch.getSocials()));
		}
		List<FieldIssue> errors = new ArrayList<>();
		normalizeIdentity(identity, errors);
		if (!errors.isEmpty()) {
			throw validation(errors);
		}
		DesignConfig design = publishedDesign(store);
		if (patch.getName() != null && patch.getLogoDataUrl() == null && design != null
				&& "generated-monogram".equals(identity.getLogoMode())) {
			identity.setLogoDataUrl(LogoGenerator.forName(identity.getName(), design));
		}
		StoreDocument saved = save(store);
		audit.logStore(userId, storeId, storeId, AuditAction.STORE_UPDATED, ip, userAgent);
		return toView(saved, granted.role(), design, true);
	}

	public StoreView patchLocale(String storeId, String userId, PatchLocaleRequest patch, Long ifMatch, String ip,
			String userAgent) {
		StoreAccess granted = access.require(storeId, userId, StoreRole.OWNER);
		StoreDocument store = granted.store();
		checkVersion(store, ifMatch);
		StoreDocument.Identity identity = store.getIdentity();
		List<FieldIssue> errors = new ArrayList<>();
		if (patch.getLanguage() != null) {
			if (!ReferenceData.LANGUAGES.contains(patch.getLanguage())) {
				errors.add(new FieldIssue("language", "must be one of en, fr, ar"));
			}
			identity.setLanguage(patch.getLanguage());
		}
		if (patch.getCountry() != null) {
			if (patch.getCountry().length() > 60) {
				errors.add(new FieldIssue("country", "must be at most 60 characters"));
			}
			identity.setCountry(patch.getCountry().trim());
		}
		if (patch.getCurrency() != null && !patch.getCurrency().equals(identity.getCurrency())) {
			if (!ReferenceData.CURRENCIES.contains(patch.getCurrency())) {
				errors.add(new FieldIssue("currency", "must be one of " + ReferenceData.CURRENCIES));
			} else if (mongo.count(Query.query(Criteria.where("storeId").is(storeId)), "orders") > 0) {
				throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CURRENCY_LOCKED,
						"The currency cannot change once the store has orders");
			}
			identity.setCurrency(patch.getCurrency());
		}
		if (!errors.isEmpty()) {
			throw validation(errors);
		}
		StoreDocument saved = save(store);
		audit.logStore(userId, storeId, storeId, AuditAction.STORE_UPDATED, ip, userAgent);
		return toView(saved, granted.role(), publishedDesign(saved), true);
	}

	private StoreDocument save(StoreDocument store) {
		try {
			return stores.save(store);
		} catch (OptimisticLockingFailureException ex) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.STALE_VERSION,
					"The store changed since you loaded it");
		}
	}

	private void checkVersion(StoreDocument store, Long ifMatch) {
		if (ifMatch != null && !ifMatch.equals(store.getVersion())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.STALE_VERSION,
					"The store changed since you loaded it");
		}
	}

	// ------------------------------------------------------------------ F-07 delete

	public void delete(String storeId, String userId, DeleteStoreRequest request, String ip, String userAgent) {
		StoreAccess granted = access.require(storeId, userId, StoreRole.OWNER);
		StoreDocument store = granted.store();
		List<FieldIssue> errors = new ArrayList<>();
		if (request == null || request.getConfirmName() == null || request.getConfirmName().isBlank()) {
			errors.add(new FieldIssue("confirmName", "is required"));
		}
		if (request == null || request.getPassword() == null || request.getPassword().isBlank()) {
			errors.add(new FieldIssue("password", "is required"));
		}
		if (!errors.isEmpty()) {
			throw validation(errors);
		}
		if (!store.getIdentity().getName().equals(request.getConfirmName().trim())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
					"The confirmation does not match the store name",
					List.of(new FieldIssue("confirmName", "does not match the store name")));
		}
		UserDocument user = users.findById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
				ErrorCode.UNAUTHENTICATED, "Authentication required"));
		if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.BAD_CREDENTIALS, "Wrong password",
					List.of(new FieldIssue("password", "is incorrect")));
		}
		Instant now = Instant.now();
		store.setStatus(StoreDocument.DELETED);
		store.setDeletedAt(now);
		store.setPurgeAt(now.plus(Duration.ofDays(30)));
		store.setDomainKey(null);
		save(store);
		audit.logStore(userId, storeId, storeId, AuditAction.STORE_DELETED, ip, userAgent);
	}

	// ------------------------------------------------------------------ F-09, F-10

	public SlugAvailability slugAvailable(String slug) {
		String base = slug == null ? "" : CatalogSeeder.slugify(slug);
		if (base.isEmpty() || base.length() > 80) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Invalid slug",
					List.of(new FieldIssue("slug", "must be 1-80 characters (a-z, 0-9, dashes)")));
		}
		if (!stores.existsBySlug(base)) {
			return new SlugAvailability(true, List.of());
		}
		List<String> suggestions = new ArrayList<>();
		for (int i = 2; suggestions.size() < 3 && i < 50; i++) {
			if (!stores.existsBySlug(base + "-" + i)) {
				suggestions.add(base + "-" + i);
			}
		}
		return new SlugAvailability(false, suggestions);
	}

	public StoreSummary summary(String storeId, String userId) {
		StoreAccess granted = access.require(storeId, userId, StoreRole.SUPPORT);
		Instant since = Instant.now().minus(Duration.ofDays(30));
		double revenue = 0;
		try {
			Aggregation aggregation = Aggregation.newAggregation(
					Aggregation.match(Criteria.where("storeId").is(storeId).and("createdAt").gte(since)
							.and("status").ne("cancelled")),
					Aggregation.group().sum("total").as("revenue"));
			Document result = mongo.aggregate(aggregation, "orders", Document.class).getUniqueMappedResult();
			if (result != null && result.get("revenue") != null) {
				revenue = Double.parseDouble(String.valueOf(result.get("revenue")));
			}
		} catch (RuntimeException ex) {
			revenue = 0;
		}
		Document last = mongo.findOne(Query.query(Criteria.where("storeId").is(storeId))
				.with(Sort.by(Sort.Direction.DESC, "createdAt")), Document.class, "orders");
		Instant lastOrderAt = last == null || last.getDate("createdAt") == null ? null
				: last.getDate("createdAt").toInstant();
		String health = StoreDocument.LIVE.equals(granted.store().getStatus()) ? "ok" : "warning";
		return new StoreSummary(storeId, counts(storeId), revenue, lastOrderAt, health);
	}

	// ------------------------------------------------------------------ design helpers

	/** The published designs of the caller's own stores, optionally limited to {@code onlyIds}. */
	public List<OtherDesign> designsOfUser(String userId, List<String> onlyIds) {
		List<String> storeIds = members.findByUserIdAndStatus(userId, StoreMemberDocument.ACTIVE).stream()
				.map(StoreMemberDocument::getStoreId).filter(id -> onlyIds == null || onlyIds.contains(id)).toList();
		if (storeIds.isEmpty()) {
			return List.of();
		}
		Map<String, StoreDocument> byId = stores.findAllById(storeIds).stream()
				.filter(s -> !StoreDocument.DELETED.equals(s.getStatus()))
				.collect(Collectors.toMap(StoreDocument::getId, Function.identity()));
		List<OtherDesign> out = new ArrayList<>();
		for (StoreDesignDocument design : designs.findByStoreIdInAndState(new ArrayList<>(byId.keySet()),
				StoreDesignDocument.PUBLISHED)) {
			StoreDocument s = byId.get(design.getStoreId());
			if (s != null && s.getPublishedDesignVersion() != null
					&& s.getPublishedDesignVersion() == design.getVersion()) {
				out.add(new OtherDesign(s.getId(), s.getIdentity().getName(), design.getConfig()));
			}
		}
		return out;
	}

	// ------------------------------------------------------------------ validation and mapping

	private record DomainResolution(String name, String mode, String registrar) {
	}

	private DomainResolution resolveDomain(StoreDtos.DomainInput in, List<FieldIssue> errors) {
		DomainValidator.Result result = domainValidator.validate(in.getName());
		if (!result.valid()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, result.code(), result.message(),
					List.of(new FieldIssue("domain.name", result.message())));
		}
		String mode = in.getMode() == null ? "bought-elsewhere" : in.getMode();
		if (!DOMAIN_MODES.contains(mode)) {
			errors.add(new FieldIssue("domain.mode", "must be one of " + DOMAIN_MODES.stream().sorted().toList()));
		}
		String registrar = in.getRegistrar() == null ? null : in.getRegistrar().trim();
		if (registrar != null && registrar.length() > 40) {
			errors.add(new FieldIssue("domain.registrar", "must be at most 40 characters"));
		}
		return new DomainResolution(result.domain(), mode, registrar);
	}

	private StoreDocument.Identity buildIdentity(StoreDtos.IdentityInput in, List<FieldIssue> errors) {
		StoreDocument.Identity identity = new StoreDocument.Identity();
		identity.setName(in.getName());
		identity.setSlogan(in.getSlogan());
		identity.setDescription(in.getDescription());
		identity.setLogoDataUrl(in.getLogoDataUrl());
		identity.setLogoMode(in.getLogoMode());
		identity.setBusinessType(in.getBusinessType());
		String customType = in.getBusinessTypeLabel() == null ? "" : in.getBusinessTypeLabel().trim();
		identity.setBusinessTypeLabel(customType.isEmpty() ? null : customType);
		if (customType.length() > 40) {
			errors.add(new FieldIssue("identity.businessTypeLabel", "must be at most 40 characters"));
		}
		identity.setLanguage(in.getLanguage());
		identity.setCurrency(in.getCurrency());
		identity.setCountry(in.getCountry());
		identity.setEmail(in.getEmail());
		identity.setPhone(in.getPhone());
		identity.setSocials(in.getSocials() == null ? new HashMap<>() : new HashMap<>(in.getSocials()));
		normalizeIdentity(identity, errors);
		if (identity.getBusinessType() == null || !reference.isBusinessType(identity.getBusinessType())) {
			errors.add(new FieldIssue("identity.businessType", "must be one of "
					+ ReferenceData.BUSINESS_TYPE_ORDER));
		}
		if (identity.getLanguage() == null || !ReferenceData.LANGUAGES.contains(identity.getLanguage())) {
			errors.add(new FieldIssue("identity.language", "must be one of en, fr, ar"));
		}
		if (identity.getCurrency() == null || !ReferenceData.CURRENCIES.contains(identity.getCurrency())) {
			errors.add(new FieldIssue("identity.currency", "must be one of " + ReferenceData.CURRENCIES));
		}
		return identity;
	}

	/** Trims and validates the fields shared by create and PATCH (rules of BACKEND-API.md section 8). */
	private void normalizeIdentity(StoreDocument.Identity identity, List<FieldIssue> errors) {
		String name = identity.getName() == null ? "" : identity.getName().trim();
		identity.setName(name);
		if (name.length() < 2 || name.length() > 60) {
			errors.add(new FieldIssue("identity.name", "must be 2-60 characters"));
		}
		String slogan = identity.getSlogan() == null ? "" : identity.getSlogan().trim();
		identity.setSlogan(slogan);
		if (slogan.length() > 80) {
			errors.add(new FieldIssue("identity.slogan", "must be at most 80 characters"));
		}
		String description = identity.getDescription() == null ? "" : identity.getDescription().trim();
		identity.setDescription(description);
		if (description.length() > 500) {
			errors.add(new FieldIssue("identity.description", "must be at most 500 characters"));
		}
		String email = identity.getEmail() == null ? "" : identity.getEmail().trim().toLowerCase();
		identity.setEmail(email);
		if (!email.isEmpty() && (email.length() > 254 || !EMAIL.matcher(email).matches())) {
			errors.add(new FieldIssue("identity.email", "must be a valid e-mail address"));
		}
		String phone = identity.getPhone() == null ? "" : identity.getPhone().trim();
		identity.setPhone(phone);
		if (!phone.isEmpty() && !PHONE.matcher(phone).matches()) {
			errors.add(new FieldIssue("identity.phone", "must be 6-20 characters: digits, spaces and + - ( )"));
		}
		String country = identity.getCountry() == null ? "" : identity.getCountry().trim();
		identity.setCountry(country);
		if (country.length() > 60) {
			errors.add(new FieldIssue("identity.country", "must be at most 60 characters"));
		}
		String mode = identity.getLogoMode() == null ? "generated-monogram" : identity.getLogoMode();
		identity.setLogoMode(mode);
		if (!LOGO_MODES.contains(mode)) {
			errors.add(new FieldIssue("identity.logoMode", "must be one of " + LOGO_MODES.stream().sorted().toList()));
		}
		String logo = identity.getLogoDataUrl();
		if (logo != null && !logo.isBlank() && (logo.length() > MAX_LOGO_CHARS
				|| !(logo.startsWith("data:image/") || logo.startsWith("https://")))) {
			errors.add(new FieldIssue("identity.logoDataUrl", "must be an image data URL of at most 1.5 MB"));
		}
		Map<String, String> socials = new LinkedHashMap<>();
		if (identity.getSocials() != null) {
			identity.getSocials().forEach((key, value) -> {
				if (!SOCIAL_KEYS.contains(key)) {
					errors.add(new FieldIssue("identity.socials." + key, "is not a supported network"));
				} else if (value != null && value.length() > 100) {
					errors.add(new FieldIssue("identity.socials." + key, "must be at most 100 characters"));
				} else if (value != null) {
					socials.put(key, value.trim());
				}
			});
		}
		identity.setSocials(socials);
	}

	private StoreDocument.Settings buildSettings(StoreDtos.SettingsInput in, String email,
			List<FieldIssue> errors) {
		StoreDocument.Settings s = defaultSettings(email);
		if (in == null) {
			return s;
		}
		if (in.getTaxRate() != null) {
			s.setTaxRate(in.getTaxRate());
		}
		if (in.getShippingFlatRate() != null) {
			s.setShippingFlatRate(in.getShippingFlatRate());
		}
		if (in.getFreeShippingOver() != null) {
			s.setFreeShippingOver(in.getFreeShippingOver());
		}
		if (in.getPickupEnabled() != null) {
			s.setPickupEnabled(in.getPickupEnabled());
		}
		if (in.getPaymentMethods() != null) {
			s.setPaymentMethods(new ArrayList<>(in.getPaymentMethods()));
		}
		if (in.getPages() != null) {
			s.setPages(new ArrayList<>(in.getPages()));
		}
		if (in.getFooterText() != null) {
			s.setFooterText(in.getFooterText());
		}
		if (in.getSocials() != null) {
			s.setSocials(new HashMap<>(in.getSocials()));
		}
		if (in.getNotificationEmail() != null) {
			s.setNotificationEmail(in.getNotificationEmail().trim().toLowerCase());
		}
		if (in.getCheckoutStyle() != null) {
			s.setCheckoutStyle(in.getCheckoutStyle());
		}
		if (in.getLegal() != null) {
			Map<String, String> legal = new HashMap<>();
			in.getLegal().forEach((key, value) -> {
				if (LEGAL_KEYS.contains(key) && value != null) {
					legal.put(key, value);
				}
			});
			s.setLegal(legal);
		}
		if (in.getTwoFactorRequired() != null) {
			s.setTwoFactorRequired(in.getTwoFactorRequired());
		}
		if (s.getTaxRate() < 0 || s.getTaxRate() > 100) {
			errors.add(new FieldIssue("settings.taxRate", "must be between 0 and 100"));
		}
		if (s.getShippingFlatRate() < 0) {
			errors.add(new FieldIssue("settings.shippingFlatRate", "must be 0 or more"));
		}
		if (s.getFreeShippingOver() < 0) {
			errors.add(new FieldIssue("settings.freeShippingOver", "must be 0 or more"));
		}
		if (s.getPaymentMethods().isEmpty()
				|| !ReferenceData.ENABLED_PAYMENT_METHODS.containsAll(s.getPaymentMethods())) {
			errors.add(new FieldIssue("settings.paymentMethods", "must be one or more of "
					+ ReferenceData.ENABLED_PAYMENT_METHODS));
		}
		if (s.getPages().size() > 20 || s.getPages().stream().anyMatch(p -> p == null || p.length() > 40)) {
			errors.add(new FieldIssue("settings.pages", "must be at most 20 names of 40 characters"));
		}
		if (s.getFooterText() != null && s.getFooterText().length() > 300) {
			errors.add(new FieldIssue("settings.footerText", "must be at most 300 characters"));
		}
		if (!CHECKOUT_STYLES.contains(s.getCheckoutStyle())) {
			errors.add(new FieldIssue("settings.checkoutStyle", "must be one-page or three-step"));
		}
		String notification = s.getNotificationEmail();
		if (notification != null && !notification.isEmpty() && !EMAIL.matcher(notification).matches()) {
			errors.add(new FieldIssue("settings.notificationEmail", "must be a valid e-mail address"));
		}
		return s;
	}

	private List<DiscountDocument> buildDiscounts(StoreDtos.SettingsInput in, List<FieldIssue> errors) {
		List<StoreDtos.DiscountInput> inputs = in != null && in.getDiscounts() != null ? in.getDiscounts()
				: defaultDiscounts();
		if (inputs.size() > 20) {
			errors.add(new FieldIssue("settings.discounts", "at most 20 discounts"));
			return List.of();
		}
		List<DiscountDocument> out = new ArrayList<>();
		Set<String> codes = new HashSet<>();
		for (int i = 0; i < inputs.size(); i++) {
			StoreDtos.DiscountInput d = inputs.get(i);
			String field = "settings.discounts[" + i + "]";
			String code = d.getCode() == null ? "" : d.getCode().trim().toUpperCase();
			if (!DISCOUNT_CODE.matcher(code).matches() || !codes.add(code)) {
				errors.add(new FieldIssue(field + ".code", "must be a unique code of 3-24 letters, digits, - or _"));
			}
			String type = d.getType();
			if (type == null || !DISCOUNT_TYPES.contains(type)) {
				errors.add(new FieldIssue(field + ".type", "must be percentage, fixed or shipping"));
				continue;
			}
			double value = d.getValue() == null ? 0 : d.getValue();
			if (("percentage".equals(type) && (value < 1 || value > 100)) || ("fixed".equals(type) && value <= 0)) {
				errors.add(new FieldIssue(field + ".value", "is out of range for this discount type"));
			}
			double minimum = d.getMinimum() == null ? 0 : d.getMinimum();
			int limit = d.getUsageLimit() == null ? 0 : d.getUsageLimit();
			if (minimum < 0 || limit < 0) {
				errors.add(new FieldIssue(field, "minimum and usageLimit must be 0 or more"));
			}
			out.add(DiscountDocument.builder().code(code).type(type)
					.value(BigDecimal.valueOf(value)).minimum(BigDecimal.valueOf(minimum))
					.expiresAt(d.getExpiresAt() == null ? null : Instant.ofEpochMilli(d.getExpiresAt()))
					.usageLimit(limit).active(d.getActive() == null || d.getActive()).build());
		}
		return out;
	}

	private static List<StoreDtos.DiscountInput> defaultDiscounts() {
		StoreDtos.DiscountInput welcome = new StoreDtos.DiscountInput();
		welcome.setCode("WELCOME10");
		welcome.setType("percentage");
		welcome.setValue(10.0);
		welcome.setUsageLimit(1000);
		StoreDtos.DiscountInput freeShip = new StoreDtos.DiscountInput();
		freeShip.setCode("FREESHIP");
		freeShip.setType("shipping");
		freeShip.setValue(0.0);
		freeShip.setUsageLimit(1000);
		return List.of(welcome, freeShip);
	}

	/** Port of {@code createDefaultSettings}. */
	public static StoreDocument.Settings defaultSettings(String email) {
		StoreDocument.Settings s = new StoreDocument.Settings();
		s.setTaxRate(7);
		s.setShippingFlatRate(12);
		s.setFreeShippingOver(150);
		s.setPickupEnabled(true);
		s.setPaymentMethods(new ArrayList<>(List.of(ReferenceData.CASH_ON_DELIVERY)));
		s.setPages(new ArrayList<>(List.of("About", "Contact", "Shipping", "Returns", "Privacy", "Terms", "FAQ")));
		s.setFooterText("Considered goods, delivered with care.");
		s.setSocials(new HashMap<>());
		s.setNotificationEmail(email == null || email.isBlank() ? "hello@example.com" : email);
		s.setCheckoutStyle("one-page");
		Map<String, String> legal = new HashMap<>();
		legal.put("shipping", "Orders are prepared within two working days. Tracking is sent as soon as your parcel "
				+ "leaves our studio.");
		legal.put("returns", "Unused items can be returned within 14 days of delivery. Contact us and we will guide "
				+ "you through the simple return process.");
		legal.put("privacy", "This demonstration stores information only in your browser. No personal information "
				+ "is sent to a server.");
		legal.put("terms", "These are demonstration terms. Replace them with your own legally reviewed conditions "
				+ "before accepting real orders.");
		legal.put("faq", "Our support team replies within one working day.");
		s.setLegal(legal);
		return s;
	}

	private static ApiException validation(List<FieldIssue> errors) {
		FieldIssue first = errors.get(0);
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
				first.field() + ": " + first.message(), errors);
	}

	private String hash(Object value) {
		try {
			byte[] json = mapper.writeValueAsBytes(value);
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
		} catch (Exception ex) {
			throw new IllegalStateException("Cannot hash request", ex);
		}
	}
}
