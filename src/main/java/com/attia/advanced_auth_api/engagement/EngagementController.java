package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.engagement.CartService.CartView;
import com.attia.advanced_auth_api.engagement.CartService.Created;
import com.attia.advanced_auth_api.engagement.ReviewService.ReviewList;
import com.attia.advanced_auth_api.engagement.ReviewService.Submit;
import com.attia.advanced_auth_api.engagement.ReviewService.Testimonial;
import com.attia.advanced_auth_api.engagement.StockAlertService.Subscribed;
import com.attia.advanced_auth_api.engagement.WishlistService.WishlistView;
import com.attia.advanced_auth_api.order.OrderDtos.LineRequest;
import com.attia.advanced_auth_api.shopper.ShopperSession;
import com.attia.advanced_auth_api.shopper.ShopperSession.Principal;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T-21 … T-28 (server carts), T-40 … T-43 (wishlist) and T-50 … T-56 (newsletter, contact, reviews, stock alerts,
 * testimonials). Everything here is public; a signed-in shopper is recognised by the bearer token, an anonymous
 * one by {@code X-Cart-Token} / {@code X-Wishlist-Token}.
 */
@RestController
@RequestMapping("/api/v1/public/stores/{storeKey}")
public class EngagementController {
	public record LinesBody(List<LineRequest> lines, String couponCode) {
	}

	public record QuantityBody(Integer quantity) {
	}

	public record NewsletterBody(String email, String source) {
	}

	public record ContactBody(String name, String email, String message, String honeypot) {
	}

	public record StockAlertBody(String email) {
	}

	public record WishlistMergeBody(List<String> productIds) {
	}

	private final StorefrontService storefront;
	private final ShopperSession session;
	private final CartService carts;
	private final WishlistService wishlists;
	private final NewsletterService newsletter;
	private final ContactService contact;
	private final ReviewService reviews;
	private final StockAlertService stockAlerts;
	private final ShareService shares;

	public EngagementController(StorefrontService storefront, ShopperSession session, CartService carts,
			WishlistService wishlists, NewsletterService newsletter, ContactService contact, ReviewService reviews,
			StockAlertService stockAlerts, ShareService shares) {
		this.storefront = storefront;
		this.session = session;
		this.carts = carts;
		this.wishlists = wishlists;
		this.newsletter = newsletter;
		this.contact = contact;
		this.reviews = reviews;
		this.stockAlerts = stockAlerts;
		this.shares = shares;
	}

	private StoreDocument store(String key, String domain) {
		return storefront.resolve(key, domain);
	}

	// ------------------------------------------------------------------ carts

	@PostMapping("/cart")
	public ResponseEntity<ApiResponse<Created>> createCart(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Created created = carts.create(store, session.optional(request, store));
		ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
		if (created.token() != null) {
			response.header("X-Cart-Token", created.token());
		}
		return response.body(ApiResponse.success("Cart created", created));
	}

	@GetMapping("/cart")
	public ResponseEntity<ApiResponse<CartView>> cart(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token,
			@RequestParam(name = "delivery", required = false) String delivery, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.get(store, session.optional(request, store), token,
				delivery)));
	}

	@PutMapping("/cart/lines")
	public ResponseEntity<ApiResponse<CartView>> replaceLines(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, @RequestBody LinesBody body,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.replace(store, session.optional(request, store),
				token, body.lines(), body.couponCode())));
	}

	@PostMapping("/cart/lines")
	public ResponseEntity<ApiResponse<CartView>> addLine(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, @RequestBody LineRequest body,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.add(store, session.optional(request, store), token,
				body)));
	}

	@PatchMapping("/cart/lines/{lineId}")
	public ResponseEntity<ApiResponse<CartView>> quantity(@PathVariable String storeKey, @PathVariable String lineId,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, @RequestBody QuantityBody body,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.setQuantity(store, session.optional(request, store),
				token, lineId, body.quantity())));
	}

	@DeleteMapping("/cart/lines/{lineId}")
	public ResponseEntity<ApiResponse<CartView>> removeLine(@PathVariable String storeKey,
			@PathVariable String lineId, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.removeLine(store, session.optional(request, store),
				token, lineId)));
	}

	@DeleteMapping("/cart")
	public ResponseEntity<Void> clearCart(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		carts.clear(store, session.optional(request, store), token);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/cart/merge")
	public ResponseEntity<ApiResponse<CartView>> mergeCart(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Cart-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal shopper = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", carts.merge(store, shopper, token)));
	}

	// ------------------------------------------------------------------ wishlist

	@GetMapping("/wishlist")
	public ResponseEntity<ApiResponse<WishlistView>> wishlist(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Wishlist-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", wishlists.get(store, session.optional(request, store),
				token)));
	}

	@PutMapping("/wishlist/{productId}")
	public ResponseEntity<ApiResponse<WishlistView>> addWish(@PathVariable String storeKey,
			@PathVariable String productId, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Wishlist-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		WishlistView view = wishlists.add(store, session.optional(request, store), token, productId);
		ResponseEntity.BodyBuilder response = ResponseEntity.ok();
		if (view.token() != null) {
			response.header("X-Wishlist-Token", view.token());
		}
		return response.body(ApiResponse.success("OK", view));
	}

	@DeleteMapping("/wishlist/{productId}")
	public ResponseEntity<ApiResponse<WishlistView>> removeWish(@PathVariable String storeKey,
			@PathVariable String productId, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Wishlist-Token", required = false) String token, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		return ResponseEntity.ok(ApiResponse.success("OK", wishlists.remove(store, session.optional(request, store),
				token, productId)));
	}

	@PostMapping("/wishlist/merge")
	public ResponseEntity<ApiResponse<WishlistView>> mergeWishlist(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "X-Wishlist-Token", required = false) String token,
			@RequestBody(required = false) WishlistMergeBody body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal shopper = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", wishlists.merge(store, shopper, token,
				body == null ? List.of() : body.productIds())));
	}

	// ------------------------------------------------------------------ newsletter, contact

	@PostMapping("/newsletter")
	public ResponseEntity<ApiResponse<Map<String, Object>>> subscribe(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestBody NewsletterBody body) {
		newsletter.subscribe(store(storeKey, domain), body.email(), body.source());
		return ResponseEntity.ok(ApiResponse.success("Check your inbox to confirm", Map.of("status",
				"confirmation-sent")));
	}

	@GetMapping("/newsletter/confirm")
	public ResponseEntity<ApiResponse<Map<String, Object>>> confirm(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestParam("token") String token) {
		return ResponseEntity.ok(ApiResponse.success("Subscribed", newsletter.confirm(store(storeKey, domain),
				token)));
	}

	@GetMapping("/newsletter/unsubscribe")
	public ResponseEntity<ApiResponse<Map<String, Object>>> unsubscribe(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestParam("token") String token) {
		return ResponseEntity.ok(ApiResponse.success("Unsubscribed", newsletter.unsubscribe(store(storeKey, domain),
				token)));
	}

	@PostMapping("/contact")
	public ResponseEntity<ApiResponse<Map<String, Object>>> contact(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestBody ContactBody body) {
		contact.submit(store(storeKey, domain), body.name(), body.email(), body.message(), body.honeypot());
		// bots get exactly the same answer as people
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success("Message sent",
				Map.of("status", "received")));
	}

	// ------------------------------------------------------------------ reviews, stock alerts, testimonials

	@GetMapping("/products/{slug}/reviews")
	public ResponseEntity<ApiResponse<ReviewList>> reviews(@PathVariable String storeKey, @PathVariable String slug,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestParam(name = "page", defaultValue = "1") int page,
			@RequestParam(name = "pageSize", defaultValue = "10") int pageSize,
			@RequestParam(name = "sort", required = false) String sort) {
		return ResponseEntity.ok(ApiResponse.success("OK", reviews.list(store(storeKey, domain), slug, page,
				pageSize, sort)));
	}

	@PostMapping("/products/{slug}/reviews")
	public ResponseEntity<ApiResponse<Map<String, Object>>> review(@PathVariable String storeKey,
			@PathVariable String slug, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestBody Submit body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Optional<Principal> shopper = session.optional(request, store);
		ReviewDocument saved = reviews.submit(store, slug, shopper, body);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Thanks! Your review will appear "
				+ "once it has been approved", Map.of("id", saved.getId(), "status", saved.getStatus(),
						"verifiedPurchase", saved.isVerifiedPurchase())));
	}

	@PostMapping("/products/{slug}/stock-alerts")
	public ResponseEntity<ApiResponse<Subscribed>> stockAlert(@PathVariable String storeKey,
			@PathVariable String slug, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestBody StockAlertBody body) {
		return ResponseEntity.ok(ApiResponse.success("OK", stockAlerts.subscribe(store(storeKey, domain), slug,
				body.email())));
	}

	/** T-57: the short link of a product page (idempotent). */
	@PostMapping("/products/{slug}/share")
	public ResponseEntity<ApiResponse<ShareService.Share>> share(@PathVariable String storeKey,
			@PathVariable String slug, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		return ResponseEntity.ok(ApiResponse.success("OK", shares.create(store(storeKey, domain), slug)));
	}

	/** T-57: where a short link leads. */
	@GetMapping("/share/{code}")
	public ResponseEntity<ApiResponse<ShareService.Target>> resolveShare(@PathVariable String storeKey,
			@PathVariable String code, @RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		return ResponseEntity.ok(ApiResponse.success("OK", shares.resolve(store(storeKey, domain), code)));
	}

	@GetMapping("/testimonials")
	public ResponseEntity<ApiResponse<List<Testimonial>>> testimonials(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestParam(name = "limit", defaultValue = "6") int limit) {
		return ResponseEntity.ok(ApiResponse.success("OK", reviews.testimonials(store(storeKey, domain), limit)));
	}
}
