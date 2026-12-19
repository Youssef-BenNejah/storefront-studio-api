package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * T-55: "notify me when back in stock". A sweep (rather than a hook in every place stock can change: edits, stock
 * adjustments, cancellations, refunds) mails each waiting address once as soon as the product has stock again.
 */
@Service
public class StockAlertService {
	private static final Logger log = LoggerFactory.getLogger(StockAlertService.class);

	public record Subscribed(boolean subscribed, boolean inStock) {
	}

	private final MongoTemplate mongo;
	private final StorefrontService storefront;
	private final MailService mail;
	private final AppProperties app;

	public StockAlertService(MongoTemplate mongo, StorefrontService storefront, MailService mail, AppProperties app) {
		this.mongo = mongo;
		this.storefront = storefront;
		this.mail = mail;
		this.app = app;
	}

	/** Idempotent. A product that is already in stock is not worth waiting for: {@code inStock} says so. */
	public Subscribed subscribe(StoreDocument store, String slug, String rawEmail) {
		PublicProduct product = storefront.product(store, slug).product();
		String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
		if (!NewsletterService.EMAIL.matcher(email).matches() || email.length() > 254) {
			throw new Issues().add("email", "must be a valid e-mail address").asException();
		}
		if (product.stock() > 0) {
			return new Subscribed(false, true);
		}
		try {
			mongo.insert(StockAlertDocument.builder().storeId(store.getId()).productId(product.id()).email(email)
					.createdAt(Instant.now()).build());
		} catch (DuplicateKeyException ex) {
			// already waiting: same answer
		}
		return new Subscribed(true, false);
	}

	@Scheduled(fixedDelayString = "${engagement.stock-alert-sweep-ms:60000}",
			initialDelayString = "${engagement.stock-alert-sweep-ms:60000}")
	public void scheduled() {
		sweep();
	}

	/** Mails and marks every waiting alert whose product has stock again; returns how many were sent. */
	public int sweep() {
		List<StockAlertDocument> waiting = mongo.find(Query.query(Criteria.where("notifiedAt").is(null))
				.with(Sort.by("createdAt")).limit(500), StockAlertDocument.class);
		Map<String, ProductDocument> products = new HashMap<>();
		Map<String, StoreDocument> stores = new HashMap<>();
		int sent = 0;
		for (StockAlertDocument alert : waiting) {
			ProductDocument product = products.computeIfAbsent(alert.getProductId(), id -> ObjectId.isValid(id)
					? mongo.findById(id, ProductDocument.class) : null);
			if (product == null || product.getDeletedAt() != null) {
				mongo.remove(alert);
				continue;
			}
			if (product.getStock() <= 0 || !"active".equals(product.getStatus())) {
				continue;
			}
			StoreDocument store = stores.computeIfAbsent(alert.getStoreId(), id -> mongo.findById(id,
					StoreDocument.class));
			if (store == null || !StoreDocument.LIVE.equals(store.getStatus())) {
				continue;
			}
			// claim first: two nodes sweeping at once must not send the mail twice
			boolean claimed = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(alert.getId()))
					.and("notifiedAt").is(null)), new Update().set("notifiedAt", Instant.now()),
					StockAlertDocument.class).getModifiedCount() == 1;
			if (!claimed) {
				continue;
			}
			try {
				mail.sendStockAlert(alert.getEmail(), store.getIdentity().getName(), product.getTitle(),
						app.getFrontendBaseUrl() + "/site/" + store.getId() + "/product/" + product.getSlug());
				sent++;
			} catch (RuntimeException ex) {
				log.warn("Stock alert for {} could not be sent: {}", alert.getEmail(), ex.toString());
			}
		}
		return sent;
	}
}
