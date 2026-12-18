package com.attia.advanced_auth_api.catalog;

import com.attia.advanced_auth_api.catalog.CatalogDtos.CategoryRequest;
import com.attia.advanced_auth_api.catalog.CatalogDtos.CategoryView;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.media.MediaAssetDocument;
import com.attia.advanced_auth_api.media.MediaAssetRepository;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.service.AuditService;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** N-01 … N-06 (BACKEND-API.md section 5.N). */
@Service
public class CategoryService {
	private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");

	private final CategoryRepository categories;
	private final MediaAssetRepository assets;
	private final MediaService media;
	private final MongoTemplate mongo;
	private final AuditService audit;

	public CategoryService(CategoryRepository categories, MediaAssetRepository assets, MediaService media,
			MongoTemplate mongo, AuditService audit) {
		this.categories = categories;
		this.assets = assets;
		this.media = media;
		this.mongo = mongo;
		this.audit = audit;
	}

	public List<CategoryView> list(String storeId) {
		Map<String, Long> counts = productCounts(storeId);
		return categories.findByStoreIdOrderByPositionAsc(storeId).stream()
				.map(c -> view(c, counts.getOrDefault(c.getId(), 0L))).toList();
	}

	public CategoryView getView(String storeId, String categoryId) {
		CategoryDocument category = get(storeId, categoryId);
		return view(category, productCounts(storeId).getOrDefault(category.getId(), 0L));
	}

	public CategoryDocument get(String storeId, String categoryId) {
		if (categoryId == null || !ObjectId.isValid(categoryId)) {
			throw notFound();
		}
		return categories.findByStoreIdAndId(storeId, categoryId).orElseThrow(CategoryService::notFound);
	}

	public CategoryView create(String storeId, String userId, CategoryRequest request, String ip, String agent) {
		CategoryDocument category = new CategoryDocument();
		category.setStoreId(storeId);
		category.setPosition(categories.findByStoreIdOrderByPositionAsc(storeId).size());
		apply(storeId, category, request);
		CategoryDocument saved = save(category);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.CATEGORY_CREATED, ip, agent);
		return view(saved, 0);
	}

	public CategoryView update(String storeId, String userId, String categoryId, CategoryRequest request, String ip,
			String agent) {
		CategoryDocument category = get(storeId, categoryId);
		apply(storeId, category, request);
		CategoryDocument saved = save(category);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.CATEGORY_UPDATED, ip, agent);
		return view(saved, productCounts(storeId).getOrDefault(saved.getId(), 0L));
	}

	/** N-05: {@code ids} must be exactly the store's categories in the wanted order. */
	public List<CategoryView> reorder(String storeId, String userId, List<String> ids, String ip, String agent) {
		List<CategoryDocument> current = categories.findByStoreIdOrderByPositionAsc(storeId);
		Set<String> existing = new HashSet<>();
		current.forEach(c -> existing.add(c.getId()));
		if (ids == null || ids.size() != existing.size() || !existing.equals(new HashSet<>(ids))) {
			throw new Issues().add("ids", "send every category id of this store exactly once").asException();
		}
		for (int position = 0; position < ids.size(); position++) {
			mongo.updateFirst(new Query(Criteria.where("storeId").is(storeId).and("_id")
					.is(new ObjectId(ids.get(position)))), new Update().set("position", position)
					.set("updatedAt", Instant.now()), CategoryDocument.class);
		}
		audit.logStore(userId, storeId, null, AuditAction.CATEGORY_UPDATED, ip, agent);
		return list(storeId);
	}

	/** N-06: refuses when products still use the category, unless {@code moveTo} names another one of the store. */
	public void delete(String storeId, String userId, String categoryId, String moveTo, String ip, String agent) {
		CategoryDocument category = get(storeId, categoryId);
		long inUse = mongo.count(new Query(Criteria.where("storeId").is(storeId).and("categoryId")
				.is(category.getId()).and("deletedAt").is(null)), ProductDocument.class);
		if (inUse > 0) {
			if (moveTo == null || moveTo.isBlank()) {
				throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CATEGORY_NOT_EMPTY,
						"This category has " + inUse + " product(s); pass ?moveTo=<categoryId> to move them");
			}
			if (moveTo.equals(category.getId())) {
				throw new Issues().add("moveTo", "must be a different category").asException();
			}
			CategoryDocument target = categories.findByStoreIdAndId(storeId,
					ObjectId.isValid(moveTo) ? moveTo : "000000000000000000000000")
					.orElseThrow(() -> new Issues().add("moveTo", "category not found").asException());
			mongo.updateMulti(new Query(Criteria.where("storeId").is(storeId).and("categoryId")
					.is(category.getId())), new Update().set("categoryId", target.getId())
					.set("updatedAt", Instant.now()), ProductDocument.class);
		}
		categories.delete(category);
		List<CategoryDocument> rest = categories.findByStoreIdOrderByPositionAsc(storeId);
		for (int i = 0; i < rest.size(); i++) {
			if (rest.get(i).getPosition() != i) {
				rest.get(i).setPosition(i);
				categories.save(rest.get(i));
			}
		}
		audit.logStore(userId, storeId, categoryId, AuditAction.CATEGORY_DELETED, ip, agent);
	}

	private Map<String, Long> productCounts(String storeId) {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("storeId").is(storeId).and("deletedAt").is(null)),
				Aggregation.group("categoryId").count().as("n"));
		Map<String, Long> out = new HashMap<>();
		for (Document row : mongo.aggregate(aggregation, "products", Document.class)) {
			out.put(String.valueOf(row.get("_id")), ((Number) row.get("n")).longValue());
		}
		return out;
	}

	private void apply(String storeId, CategoryDocument c, CategoryRequest r) {
		Issues issues = new Issues();
		String name = r.getName() == null ? "" : r.getName().trim();
		if (name.length() < 2 || name.length() > 60) {
			issues.add("name", "must be between 2 and 60 characters");
		}
		String description = r.getDescription() == null ? "" : r.getDescription().trim();
		if (description.length() > 500) {
			issues.add("description", "at most 500 characters");
		}
		String slug = r.getSlug() == null ? "" : r.getSlug().trim().toLowerCase(Locale.ROOT);
		boolean auto = slug.isEmpty();
		if (!auto && (slug.length() > 80 || !SLUG.matcher(slug).matches())) {
			issues.add("slug", "lowercase letters, digits and single dashes, at most 80 characters");
		}
		String assetId = r.getImageAssetId() == null || r.getImageAssetId().isBlank() ? null : r.getImageAssetId();
		if (assetId != null) {
			Optional<MediaAssetDocument> asset = ObjectId.isValid(assetId)
					? assets.findByStoreIdAndId(storeId, assetId) : Optional.empty();
			if (asset.isEmpty()) {
				issues.add("imageAssetId", "image not found in this store");
			}
		}
		issues.throwIfAny();
		String id = c.getId();
		if (auto) {
			String base = CatalogSeeder.slugify(name).replaceAll("[^a-z0-9-]", "").replaceAll("-{2,}", "-")
					.replaceAll("^-|-$", "");
			Predicate<String> taken = candidate -> categories.findByStoreIdAndSlug(storeId, candidate)
					.map(o -> !o.getId().equals(id)).orElse(false);
			slug = base.isEmpty() ? "category" : base;
			String candidate = slug;
			for (int n = 2; taken.test(candidate); n++) {
				candidate = slug + "-" + n;
			}
			slug = candidate;
		} else {
			Optional<CategoryDocument> clash = categories.findByStoreIdAndSlug(storeId, slug);
			if (clash.isPresent() && !clash.get().getId().equals(id)) {
				throw Issues.conflict(ErrorCode.SLUG_TAKEN, "slug", "This slug is already used by another category");
			}
		}
		c.setName(name);
		c.setSlug(slug);
		c.setDescription(description);
		c.setImageAssetId(assetId);
		if (r.getArt() != null) {
			c.setArt(r.getArt());
		}
		if (r.getVisible() != null) {
			c.setVisible(r.getVisible());
		}
	}

	private CategoryDocument save(CategoryDocument category) {
		try {
			return categories.save(category);
		} catch (DuplicateKeyException ex) {
			throw Issues.conflict(ErrorCode.SLUG_TAKEN, "slug", "This slug is already used by another category");
		}
	}

	private CategoryView view(CategoryDocument c, long productCount) {
		String imageUrl = null;
		if (c.getImageAssetId() != null) {
			imageUrl = assets.findById(c.getImageAssetId()).map(a -> media.absolute(a.getUrl())).orElse(null);
		}
		return new CategoryView(c.getId(), c.getName(), c.getSlug(), c.getDescription(), c.getArt(),
				c.getImageAssetId(), imageUrl, c.getPosition(), c.isVisible(), productCount, c.getCreatedAt(),
				c.getUpdatedAt());
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Category not found");
	}
}
