package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.notification.NotificationService;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.shopper.ShopperDocument;
import com.attia.advanced_auth_api.shopper.ShopperRepository;
import com.attia.advanced_auth_api.shopper.ShopperSession.Principal;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import com.attia.advanced_auth_api.webhook.WebhookService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * T-53 … T-54 and T-56 (the shopper side) plus the moderation queue of the admin. Nothing a shopper writes is public
 * until a MANAGER approves it; the product's {@code rating} and {@code reviewCount} follow the approved reviews.
 */
@Service
public class ReviewService {
	private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
	public static final Set<String> STATUSES = Set.of("pending", "approved", "rejected");

	public record Submit(String name, Integer rating, String title, String body) {
	}

	public record PublicReview(String id, String name, int rating, String title, String body,
			boolean verifiedPurchase, Instant createdAt) {
	}

	public record Histogram(double average, int count, Map<String, Integer> stars) {
	}

	public record ReviewList(List<PublicReview> items, int page, int pageSize, long total, int totalPages,
			Histogram histogram) {
	}

	public record Testimonial(String id, String name, int rating, String title, String body, String productTitle,
			String productSlug, boolean verifiedPurchase, Instant createdAt) {
	}

	public record AdminReview(String id, String productId, String productTitle, String productSlug, String name,
			int rating, String title, String body, String status, boolean verifiedPurchase, boolean hasAccount,
			Instant createdAt, Instant moderatedAt) {
	}

	private final MongoTemplate mongo;
	private final StorefrontService storefront;
	private final ShopperRepository shoppers;
	private final NotificationService notifications;
	private final AuditService audit;
	private final WebhookService webhooks;

	public ReviewService(MongoTemplate mongo, StorefrontService storefront, ShopperRepository shoppers,
			NotificationService notifications, AuditService audit, WebhookService webhooks) {
		this.mongo = mongo;
		this.storefront = storefront;
		this.shoppers = shoppers;
		this.notifications = notifications;
		this.audit = audit;
		this.webhooks = webhooks;
	}

	// ------------------------------------------------------------------ T-54

	public ReviewDocument submit(StoreDocument store, String slug, Optional<Principal> shopper, Submit in) {
		PublicProduct product = storefront.product(store, slug).product();
		ShopperDocument account = shopper.flatMap(p -> shoppers.findByStoreIdAndId(store.getId(), p.shopperId()))
				.orElse(null);
		Issues issues = new Issues();
		String name = in.name() == null || in.name().isBlank() ? (account == null ? "" : account.getName())
				: in.name().trim();
		String title = in.title() == null ? "" : in.title().trim();
		String body = in.body() == null ? "" : in.body().trim();
		if (name.isEmpty() || name.length() > 80) {
			issues.add("name", "is required (80 characters at most)");
		}
		if (in.rating() == null || in.rating() < 1 || in.rating() > 5) {
			issues.add("rating", "must be between 1 and 5");
		}
		if (title.length() > 120) {
			issues.add("title", "must be at most 120 characters");
		}
		if (body.length() < 10 || body.length() > 2000) {
			issues.add("body", "must be between 10 and 2000 characters");
		}
		issues.throwIfAny();
		if (account != null && mongo.exists(Query.query(Criteria.where("storeId").is(store.getId())
				.and("productId").is(product.id()).and("shopperId").is(account.getId())), ReviewDocument.class)) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "You already reviewed this product");
		}
		boolean verified = account != null && account.getCustomerId() != null && mongo.exists(Query.query(
				Criteria.where("storeId").is(store.getId()).and("customerId").is(account.getCustomerId())
						.and("status").ne(OrderDocument.CANCELLED).and("lines.productId").is(product.id())),
				OrderDocument.class);
		ReviewDocument saved = mongo.insert(ReviewDocument.builder().storeId(store.getId()).productId(product.id())
				.productTitle(product.title()).productSlug(product.slug())
				.shopperId(account == null ? null : account.getId()).name(name).rating(in.rating()).title(title)
				.body(body).status(ReviewDocument.PENDING).verifiedPurchase(verified).createdAt(Instant.now())
				.build());
		try {
			notifications.create(store.getId(), "review.new", "New review to moderate",
					name + " rated " + product.title() + " " + in.rating() + "/5", "/reviews");
			webhooks.emit(store.getId(), "review.created", Map.of("reviewId", saved.getId(), "productId",
					product.id(), "rating", saved.getRating(), "status", saved.getStatus()));
		} catch (RuntimeException ex) {
			log.warn("Review {} saved but a side effect failed: {}", saved.getId(), ex.toString());
		}
		return saved;
	}

	// ------------------------------------------------------------------ T-53

	public ReviewList list(StoreDocument store, String slug, int page, int pageSize, String sort) {
		PublicProduct product = storefront.product(store, slug).product();
		Sort order = switch (sort == null ? "" : sort) {
			case "highest" -> Sort.by(Sort.Direction.DESC, "rating").and(Sort.by(Sort.Direction.DESC, "createdAt"));
			case "lowest" -> Sort.by(Sort.Direction.ASC, "rating").and(Sort.by(Sort.Direction.DESC, "createdAt"));
			default -> Sort.by(Sort.Direction.DESC, "createdAt");
		};
		int size = Math.max(1, Math.min(pageSize, 50));
		int index = Math.max(page, 1) - 1;
		Query query = Query.query(Criteria.where("storeId").is(store.getId()).and("productId").is(product.id())
				.and("status").is(ReviewDocument.APPROVED));
		long total = mongo.count(query, ReviewDocument.class);
		List<PublicReview> items = mongo.find(Query.of(query).with(PageRequest.of(index, size, order)),
				ReviewDocument.class).stream().map(r -> new PublicReview(r.getId(), r.getName(), r.getRating(),
						r.getTitle(), r.getBody(), r.isVerifiedPurchase(), r.getCreatedAt())).toList();
		return new ReviewList(items, index + 1, size, total, (int) Math.ceil(total / (double) size),
				histogram(store.getId(), product.id()));
	}

	Histogram histogram(String storeId, String productId) {
		Map<String, Integer> stars = new LinkedHashMap<>();
		for (int i = 5; i >= 1; i--) {
			stars.put(String.valueOf(i), 0);
		}
		int count = 0;
		int sum = 0;
		List<Document> rows = mongo.getCollection("reviews").aggregate(List.of(new Document("$match",
				new Document("storeId", storeId).append("productId", productId).append("status",
						ReviewDocument.APPROVED)), new Document("$group", new Document("_id", "$rating").append(
								"n", new Document("$sum", 1))))).into(new java.util.ArrayList<>());
		for (Document row : rows) {
			int rating = ((Number) row.get("_id")).intValue();
			int n = ((Number) row.get("n")).intValue();
			stars.put(String.valueOf(rating), n);
			count += n;
			sum += rating * n;
		}
		double average = count == 0 ? 0 : Math.round(sum * 10.0 / count) / 10.0;
		return new Histogram(average, count, stars);
	}

	// ------------------------------------------------------------------ T-56

	/** The best approved reviews of the whole store: 4 stars or more, with a real sentence. */
	public List<Testimonial> testimonials(StoreDocument store, int limit) {
		Query query = Query.query(Criteria.where("storeId").is(store.getId()).and("status")
				.is(ReviewDocument.APPROVED).and("rating").gte(4).and("body").regex("^[\\s\\S]{20,}$"))
				.with(Sort.by(Sort.Order.desc("rating"), Sort.Order.desc("createdAt")))
				.limit(Math.max(1, Math.min(limit, 12)));
		return mongo.find(query, ReviewDocument.class).stream().map(r -> new Testimonial(r.getId(), r.getName(),
				r.getRating(), r.getTitle(), r.getBody(), r.getProductTitle(), r.getProductSlug(),
				r.isVerifiedPurchase(), r.getCreatedAt())).toList();
	}

	// ------------------------------------------------------------------ admin moderation

	public Page<AdminReview> adminList(String storeId, String status, String productId, Pageable pageable) {
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (status != null && !status.isBlank()) {
			if (!STATUSES.contains(status)) {
				throw new Issues().add("status", "must be pending, approved or rejected").asException();
			}
			criteria = criteria.and("status").is(status);
		}
		if (productId != null && !productId.isBlank()) {
			criteria = criteria.and("productId").is(productId);
		}
		Query query = Query.query(criteria);
		long total = mongo.count(query, ReviewDocument.class);
		List<AdminReview> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "createdAt"))), ReviewDocument.class).stream()
				.map(ReviewService::admin).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public long pendingCount(String storeId) {
		return mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("status")
				.is(ReviewDocument.PENDING)), ReviewDocument.class);
	}

	public AdminReview moderate(String storeId, String userId, String id, String status, String ip, String agent) {
		if (!STATUSES.contains(status == null ? "" : status)) {
			throw new Issues().add("status", "must be pending, approved or rejected").asException();
		}
		ReviewDocument review = ObjectId.isValid(id) ? mongo.findAndModify(Query.query(Criteria.where("_id")
				.is(new ObjectId(id)).and("storeId").is(storeId)), new Update().set("status", status)
						.set("moderatedBy", userId).set("moderatedAt", Instant.now()),
				FindAndModifyOptions.options().returnNew(true), ReviewDocument.class) : null;
		if (review == null) {
			throw notFound();
		}
		recompute(storeId, review.getProductId());
		audit.logEvent("USER", userId, storeId, AuditAction.REVIEW_MODERATED, "review", id, Map.of("status",
				status, "productId", review.getProductId()), ip, agent);
		return admin(review);
	}

	public void delete(String storeId, String userId, String id, String ip, String agent) {
		ReviewDocument review = ObjectId.isValid(id) ? mongo.findAndRemove(Query.query(Criteria.where("_id")
				.is(new ObjectId(id)).and("storeId").is(storeId)), ReviewDocument.class) : null;
		if (review == null) {
			throw notFound();
		}
		recompute(storeId, review.getProductId());
		audit.logEvent("USER", userId, storeId, AuditAction.REVIEW_DELETED, "review", id, null, ip, agent);
	}

	/** The product's stars follow its approved reviews. */
	void recompute(String storeId, String productId) {
		Histogram h = histogram(storeId, productId);
		if (!ObjectId.isValid(productId)) {
			return;
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(productId)).and("storeId")
				.is(storeId)), new Update().set("rating", h.average()).set("reviewCount", h.count()),
				ProductDocument.class);
	}

	private static AdminReview admin(ReviewDocument r) {
		return new AdminReview(r.getId(), r.getProductId(), r.getProductTitle(), r.getProductSlug(), r.getName(),
				r.getRating(), r.getTitle(), r.getBody(), r.getStatus(), r.isVerifiedPurchase(),
				r.getShopperId() != null, r.getCreatedAt(), r.getModeratedAt());
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Review not found");
	}
}
