package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.order.OrderDtos.LineRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PriceRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PriceView;
import com.attia.advanced_auth_api.shopper.ShopperSession.Principal;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.CheckoutService;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
 * T-21 … T-28: server carts. An anonymous cart is held by the {@code X-Cart-Token} that T-21 returns once (only its
 * hash is stored); a signed-in shopper has one cart of their own. Every cart expires (TTL) unless it is touched.
 */
@Service
public class CartService {
	static final int MAX_LINES = 50;
	static final Duration ANON_TTL = Duration.ofDays(14);
	static final Duration SHOPPER_TTL = Duration.ofDays(60);

	public record CartLineView(String id, String productId, int quantity, Map<String, String> selections) {
	}

	public record CartView(String cartId, List<CartLineView> lines, String couponCode, PriceView pricing,
			Instant expiresAt) {
	}

	public record Created(String cartId, String token) {
	}

	private final MongoTemplate mongo;
	private final CheckoutService checkout;

	public CartService(MongoTemplate mongo, CheckoutService checkout) {
		this.mongo = mongo;
		this.checkout = checkout;
	}

	// ------------------------------------------------------------------ T-21

	public Created create(StoreDocument store, Optional<Principal> shopper) {
		if (shopper.isPresent()) {
			return new Created(shopperCart(store.getId(), shopper.get().shopperId()).getId(), null);
		}
		String token = TokenHasher.newOpaqueToken();
		Instant now = Instant.now();
		CartDocument cart = mongo.insert(CartDocument.builder().storeId(store.getId())
				.tokenHash(TokenHasher.sha256(token)).createdAt(now).updatedAt(now).expiresAt(now.plus(ANON_TTL))
				.build());
		return new Created(cart.getId(), token);
	}

	private CartDocument shopperCart(String storeId, String shopperId) {
		Instant now = Instant.now();
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				return mongo.findAndModify(Query.query(Criteria.where("storeId").is(storeId).and("shopperId")
						.is(shopperId)), new Update().setOnInsert("createdAt", now).setOnInsert("lines",
								new ArrayList<>()).set("updatedAt", now).set("expiresAt", now.plus(SHOPPER_TTL)),
						FindAndModifyOptions.options().upsert(true).returnNew(true), CartDocument.class);
			} catch (DuplicateKeyException ex) {
				// a parallel request created it
			}
		}
		return mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("shopperId").is(shopperId)),
				CartDocument.class);
	}

	/** The shopper's cart, or the anonymous cart behind the token; 404 when there is neither. */
	CartDocument resolve(StoreDocument store, Optional<Principal> shopper, String token) {
		if (shopper.isPresent()) {
			return shopperCart(store.getId(), shopper.get().shopperId());
		}
		CartDocument cart = token == null || token.isBlank() ? null : mongo.findOne(Query.query(Criteria
				.where("storeId").is(store.getId()).and("tokenHash").is(TokenHasher.sha256(token))
				.and("expiresAt").gt(Instant.now())), CartDocument.class);
		if (cart == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Cart not found");
		}
		return cart;
	}

	// ------------------------------------------------------------------ T-22 … T-27

	public CartView get(StoreDocument store, Optional<Principal> shopper, String token, String delivery) {
		return view(store, resolve(store, shopper, token), delivery);
	}

	public CartView replace(StoreDocument store, Optional<Principal> shopper, String token, List<LineRequest> lines,
			String couponCode) {
		CartDocument cart = resolve(store, shopper, token);
		List<CartDocument.Line> merged = new ArrayList<>();
		for (LineRequest in : lines == null ? List.<LineRequest>of() : lines) {
			merge(merged, line(in));
		}
		cart.setLines(merged);
		cart.setCouponCode(clean(couponCode));
		return save(store, cart);
	}

	public CartView add(StoreDocument store, Optional<Principal> shopper, String token, LineRequest in) {
		CartDocument cart = resolve(store, shopper, token);
		merge(cart.getLines(), line(in));
		return save(store, cart);
	}

	public CartView setQuantity(StoreDocument store, Optional<Principal> shopper, String token, String lineId,
			Integer quantity) {
		if (quantity == null || quantity < 0 || quantity > 99) {
			throw new Issues().add("quantity", "must be between 0 and 99").asException();
		}
		CartDocument cart = resolve(store, shopper, token);
		CartDocument.Line line = cart.getLines().stream().filter(l -> l.getId().equals(lineId)).findFirst()
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Line not found"));
		if (quantity == 0) {
			cart.getLines().remove(line);
		} else {
			line.setQuantity(quantity);
		}
		return save(store, cart);
	}

	public CartView removeLine(StoreDocument store, Optional<Principal> shopper, String token, String lineId) {
		CartDocument cart = resolve(store, shopper, token);
		if (!cart.getLines().removeIf(l -> l.getId().equals(lineId))) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Line not found");
		}
		return save(store, cart);
	}

	public void clear(StoreDocument store, Optional<Principal> shopper, String token) {
		CartDocument cart = resolve(store, shopper, token);
		cart.setLines(new ArrayList<>());
		cart.setCouponCode(null);
		save(store, cart);
	}

	// ------------------------------------------------------------------ T-28

	/** After sign-in: the anonymous cart joins the shopper's (quantities add up, capped at 99) and goes away. */
	public CartView merge(StoreDocument store, Principal shopper, String anonymousToken) {
		CartDocument mine = shopperCart(store.getId(), shopper.shopperId());
		CartDocument anonymous = anonymousToken == null || anonymousToken.isBlank() ? null : mongo.findOne(
				Query.query(Criteria.where("storeId").is(store.getId()).and("tokenHash")
						.is(TokenHasher.sha256(anonymousToken)).and("shopperId").is(null)), CartDocument.class);
		if (anonymous != null) {
			for (CartDocument.Line line : anonymous.getLines()) {
				merge(mine.getLines(), line);
			}
			if (mine.getCouponCode() == null) {
				mine.setCouponCode(anonymous.getCouponCode());
			}
			mongo.remove(anonymous);
		}
		return save(store, mine);
	}

	// ------------------------------------------------------------------ helpers

	private CartView save(StoreDocument store, CartDocument cart) {
		if (cart.getLines().size() > MAX_LINES) {
			throw new Issues().add("lines", "at most " + MAX_LINES + " lines").asException();
		}
		Instant now = Instant.now();
		cart.setUpdatedAt(now);
		cart.setExpiresAt(now.plus(cart.getShopperId() == null ? ANON_TTL : SHOPPER_TTL));
		mongo.save(cart);
		return view(store, cart, null);
	}

	private CartView view(StoreDocument store, CartDocument cart, String delivery) {
		PriceRequest request = new PriceRequest();
		request.setLines(cart.getLines().stream().map(l -> {
			LineRequest r = new LineRequest();
			r.setProductId(l.getProductId());
			r.setQuantity(l.getQuantity());
			r.setSelections(l.getSelections());
			return r;
		}).toList());
		request.setCouponCode(cart.getCouponCode());
		request.setDelivery(delivery);
		return new CartView(cart.getId(), cart.getLines().stream().map(l -> new CartLineView(l.getId(),
				l.getProductId(), l.getQuantity(), l.getSelections())).toList(), cart.getCouponCode(),
				checkout.price(store, request), cart.getExpiresAt());
	}

	private static CartDocument.Line line(LineRequest in) {
		Issues issues = new Issues();
		if (in == null || in.getProductId() == null || !ObjectId.isValid(in.getProductId())) {
			issues.add("productId", "is not a valid product id");
		}
		if (in == null || in.getQuantity() == null || in.getQuantity() < 1 || in.getQuantity() > 99) {
			issues.add("quantity", "must be between 1 and 99");
		}
		if (in != null && in.getSelections() != null && in.getSelections().size() > 10) {
			issues.add("selections", "at most 10 options");
		}
		issues.throwIfAny();
		CartDocument.Line line = new CartDocument.Line();
		line.setId(UUID.randomUUID().toString().substring(0, 12));
		line.setProductId(in.getProductId());
		line.setQuantity(in.getQuantity());
		line.setSelections(in.getSelections() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(
				in.getSelections()));
		return line;
	}

	/** Adds {@code line}, or its quantity to the identical product + selections already there. */
	private static void merge(List<CartDocument.Line> into, CartDocument.Line line) {
		for (CartDocument.Line existing : into) {
			if (existing.getProductId().equals(line.getProductId())
					&& existing.getSelections().equals(line.getSelections())) {
				existing.setQuantity(Math.min(99, existing.getQuantity() + line.getQuantity()));
				return;
			}
		}
		into.add(line);
	}

	private static String clean(String code) {
		return code == null || code.isBlank() ? null : code.trim().toUpperCase(java.util.Locale.ROOT);
	}
}
