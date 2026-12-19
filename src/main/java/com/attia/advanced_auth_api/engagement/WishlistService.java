package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.shopper.ShopperSession.Principal;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontDtos.PublicProduct;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * T-40 … T-43: the heart toggle. A signed-in shopper's list lives on the account; before sign-in the list is held by
 * an {@code X-Wishlist-Token} the server hands out on the first add, and T-43 folds it into the account.
 */
@Service
public class WishlistService {
	static final int MAX_ITEMS = 50;
	static final Duration ANON_TTL = Duration.ofDays(90);

	public record WishlistView(List<String> productIds, List<PublicProduct> items, String token) {
	}

	private final MongoTemplate mongo;
	private final StorefrontService storefront;

	public WishlistService(MongoTemplate mongo, StorefrontService storefront) {
		this.mongo = mongo;
		this.storefront = storefront;
	}

	public WishlistView get(StoreDocument store, Optional<Principal> shopper, String token) {
		WishlistDocument doc = find(store.getId(), shopper, token);
		return view(store, doc == null ? List.of() : doc.getProductIds(), null);
	}

	/** Idempotent add. Without a shopper and without a token a new anonymous list (and its token) is created. */
	public WishlistView add(StoreDocument store, Optional<Principal> shopper, String token, String productId) {
		if (productId == null || !ObjectId.isValid(productId)
				|| storefront.byIds(store, productId, 1).isEmpty()) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Product not found");
		}
		String issued = null;
		WishlistDocument doc = find(store.getId(), shopper, token);
		if (doc == null) {
			if (shopper.isEmpty()) {
				issued = TokenHasher.newOpaqueToken();
			}
			doc = create(store.getId(), shopper, issued);
		}
		if (!doc.getProductIds().contains(productId)) {
			if (doc.getProductIds().size() >= MAX_ITEMS) {
				throw new Issues().add("productId", "the wishlist holds at most " + MAX_ITEMS + " products")
						.asException();
			}
			doc.getProductIds().add(productId);
			save(doc);
		}
		return view(store, doc.getProductIds(), issued);
	}

	public WishlistView remove(StoreDocument store, Optional<Principal> shopper, String token, String productId) {
		WishlistDocument doc = find(store.getId(), shopper, token);
		if (doc != null && doc.getProductIds().remove(productId)) {
			save(doc);
		}
		return view(store, doc == null ? List.of() : doc.getProductIds(), null);
	}

	/** T-43: the shopper's list plus the products the browser held before sign-in, with the anonymous list removed. */
	public WishlistView merge(StoreDocument store, Principal shopper, String anonymousToken,
			List<String> localProductIds) {
		WishlistDocument mine = find(store.getId(), Optional.of(shopper), null);
		if (mine == null) {
			mine = create(store.getId(), Optional.of(shopper), null);
		}
		Set<String> all = new LinkedHashSet<>(mine.getProductIds());
		WishlistDocument anonymous = anonymousToken == null || anonymousToken.isBlank() ? null
				: find(store.getId(), Optional.empty(), anonymousToken);
		if (anonymous != null) {
			all.addAll(anonymous.getProductIds());
			mongo.remove(anonymous);
		}
		if (localProductIds != null) {
			localProductIds.stream().filter(id -> id != null && ObjectId.isValid(id)).forEach(all::add);
		}
		// only live products are kept, capped to the limit
		List<String> live = storefront.byIds(store, String.join(",", all.stream().limit(MAX_ITEMS * 2L).toList()),
				MAX_ITEMS).stream().map(PublicProduct::id).toList();
		mine.setProductIds(new ArrayList<>(live));
		save(mine);
		return view(store, mine.getProductIds(), null);
	}

	private WishlistDocument find(String storeId, Optional<Principal> shopper, String token) {
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (shopper.isPresent()) {
			criteria = criteria.and("shopperId").is(shopper.get().shopperId());
		} else if (token != null && !token.isBlank()) {
			criteria = criteria.and("tokenHash").is(TokenHasher.sha256(token));
		} else {
			return null;
		}
		return mongo.findOne(Query.query(criteria), WishlistDocument.class);
	}

	private WishlistDocument create(String storeId, Optional<Principal> shopper, String token) {
		Instant now = Instant.now();
		WishlistDocument doc = WishlistDocument.builder().storeId(storeId).createdAt(now).updatedAt(now).build();
		if (shopper.isPresent()) {
			doc.setShopperId(shopper.get().shopperId());
		} else {
			doc.setTokenHash(TokenHasher.sha256(token));
			doc.setExpiresAt(now.plus(ANON_TTL));
		}
		try {
			return mongo.insert(doc);
		} catch (DuplicateKeyException ex) {
			return find(storeId, shopper, token);
		}
	}

	private void save(WishlistDocument doc) {
		Update update = new Update().set("productIds", doc.getProductIds()).set("updatedAt", Instant.now());
		if (doc.getExpiresAt() != null) {
			update.set("expiresAt", Instant.now().plus(ANON_TTL));
		}
		mongo.findAndModify(Query.query(Criteria.where("_id").is(new ObjectId(doc.getId()))), update,
				FindAndModifyOptions.options().returnNew(true), WishlistDocument.class);
	}

	private WishlistView view(StoreDocument store, List<String> ids, String issuedToken) {
		List<PublicProduct> items = ids.isEmpty() ? List.of()
				: storefront.byIds(store, String.join(",", ids), MAX_ITEMS);
		return new WishlistView(items.stream().map(PublicProduct::id).toList(), items, issuedToken);
	}
}
