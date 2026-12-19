package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import java.security.SecureRandom;
import java.time.Instant;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * T-57: a short link for a product page. Creating one is idempotent (the same product always gets the same code) and
 * only live, visible products get one. The code carries no data: it is looked up, so a renamed product keeps its link
 * and a deleted one stops resolving.
 */
@Service
public class ShareService {
	public record Share(String code, String url) {
	}

	public record Target(String path, String productId) {
	}

	private static final String ALPHABET = "23456789abcdefghijkmnpqrstuvwxyz";
	private static final SecureRandom RANDOM = new SecureRandom();

	private final MongoTemplate mongo;
	private final StorefrontService storefront;
	private final AppProperties app;

	public ShareService(MongoTemplate mongo, StorefrontService storefront, AppProperties app) {
		this.mongo = mongo;
		this.storefront = storefront;
		this.app = app;
	}

	public Share create(StoreDocument store, String slug) {
		PublicProduct product = storefront.product(store, slug).product();
		Query mine = Query.query(Criteria.where("storeId").is(store.getId()).and("productId").is(product.id()));
		ShareLinkDocument link = mongo.findOne(mine, ShareLinkDocument.class);
		for (int attempt = 0; link == null && attempt < 5; attempt++) {
			try {
				link = mongo.insert(ShareLinkDocument.builder().storeId(store.getId()).productId(product.id())
						.code(code()).createdAt(Instant.now()).build());
			} catch (DuplicateKeyException ex) {
				// a parallel request created this product's link, or the code collided: look again, else retry
				link = mongo.findOne(mine, ShareLinkDocument.class);
			}
		}
		if (link == null) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.INTERNAL_ERROR,
					"Could not create the link, try again");
		}
		return new Share(link.getCode(), app.getFrontendBaseUrl() + "/site/" + store.getId() + "/s/" + link.getCode());
	}

	public Target resolve(StoreDocument store, String code) {
		ShareLinkDocument link = code == null || code.length() > 16 ? null
				: mongo.findOne(Query.query(Criteria.where("storeId").is(store.getId()).and("code").is(code)),
						ShareLinkDocument.class);
		ProductDocument product = link == null || !ObjectId.isValid(link.getProductId()) ? null
				: mongo.findById(link.getProductId(), ProductDocument.class);
		if (product == null || !store.getId().equals(product.getStoreId()) || !"active".equals(product.getStatus())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "This link does not exist");
		}
		return new Target("products/" + product.getSlug(), product.getId());
	}

	private static String code() {
		StringBuilder out = new StringBuilder(8);
		for (int i = 0; i < 8; i++) {
			out.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return out.toString();
	}
}
