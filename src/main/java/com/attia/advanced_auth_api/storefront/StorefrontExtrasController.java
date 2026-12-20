package com.attia.advanced_auth_api.storefront;

import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.order.OrderDtos.PublicOrderView;
import com.attia.advanced_auth_api.order.OrderService;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** T-04 (wording overrides), T-06 (PWA manifest), T-32 (magic-link order lookup) and the admin side of T-04. */
@RestController
@RequestMapping("/api/v1")
public class StorefrontExtrasController {
	private static final Set<String> LANGS = Set.of("en", "fr", "ar");
	private static final Pattern KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9]{0,39}$");

	private final StorefrontService storefront;
	private final OrderService orders;
	private final PublicCache cache;
	private final StoreAccessService access;
	private final MongoTemplate mongo;

	public StorefrontExtrasController(StorefrontService storefront, OrderService orders, PublicCache cache,
			StoreAccessService access, MongoTemplate mongo) {
		this.storefront = storefront;
		this.orders = orders;
		this.cache = cache;
		this.access = access;
		this.mongo = mongo;
	}

	public record StringsView(String lang, Map<String, String> strings) {
	}

	/** T-04: only the keys the store owner changed; the app's own dictionary stays the default. */
	@GetMapping("/public/stores/{storeKey}/strings")
	public ResponseEntity<ApiResponse<StringsView>> strings(@PathVariable String storeKey,
			@RequestParam(name = "lang", required = false) String lang,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = storefront.resolve(storeKey, domain);
		String wanted = lang == null || lang.isBlank() ? store.getIdentity().getLanguage() : lang.trim().toLowerCase();
		if (!LANGS.contains(wanted)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "lang: must be en, fr or ar",
					List.of(new FieldIssue("lang", "must be en, fr or ar")));
		}
		Map<String, String> all = store.getSettings() == null || store.getSettings().getStrings() == null ? Map.of()
				: store.getSettings().getStrings().getOrDefault(wanted, Map.of());
		return cache.respond(request, new StringsView(wanted, new LinkedHashMap<>(all)));
	}

	/** Admin side of T-04: replaces the overrides of one language (an empty map clears them). */
	@PutMapping("/stores/{storeId}/strings/{lang}")
	public ResponseEntity<ApiResponse<StringsView>> putStrings(@PathVariable String storeId,
			@PathVariable String lang, @RequestBody Map<String, String> body, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		if (!LANGS.contains(lang)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "lang: must be en, fr or ar");
		}
		List<FieldIssue> errors = new ArrayList<>();
		if (body == null || body.size() > 300) {
			errors.add(new FieldIssue("strings", "send at most 300 entries"));
		} else {
			body.forEach((k, v) -> {
				if (!KEY.matcher(k).matches()) {
					errors.add(new FieldIssue(k, "is not a valid key"));
				} else if (v == null || v.length() > 200) {
					errors.add(new FieldIssue(k, "must be at most 200 characters"));
				}
			});
		}
		if (!errors.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					errors.get(0).field() + ": " + errors.get(0).message(), errors);
		}
		Map<String, String> clean = new LinkedHashMap<>();
		body.forEach((k, v) -> clean.put(k, v.replaceAll("[<>]", "").trim()));
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new org.bson.types.ObjectId(storeId))),
				new Update().set("settings.strings." + lang, clean).currentDate("updatedAt"), StoreDocument.class);
		return ResponseEntity.ok(ApiResponse.success("Saved", new StringsView(lang, clean)));
	}

	/** T-06: an installable-app manifest made from the identity and the published palette. */
	@GetMapping(value = "/public/stores/{storeKey}/manifest.webmanifest", produces = "application/manifest+json")
	public ResponseEntity<Map<String, Object>> manifest(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		StoreDocument store = storefront.resolve(storeKey, domain);
		DesignConfig design = storefront.design(store);
		StoreDocument.Identity i = store.getIdentity();
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", i.getName());
		m.put("short_name", i.getName().length() > 12 ? i.getName().substring(0, 12).trim() : i.getName());
		if (i.getSlogan() != null && !i.getSlogan().isBlank()) {
			m.put("description", i.getSlogan());
		}
		m.put("lang", i.getLanguage());
		m.put("dir", "ar".equals(i.getLanguage()) ? "rtl" : "ltr");
		m.put("start_url", "/");
		m.put("scope", "/");
		m.put("display", "standalone");
		m.put("theme_color", design.getPalette().getPrimary());
		m.put("background_color", design.getPalette().getBackground());
		String logo = storefront.config(store).identity().logoUrl();
		if (logo != null) {
			m.put("icons", List.of(Map.of("src", logo, "sizes", "512x512", "purpose", "any")));
		}
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/manifest+json"))
				.cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic()).body(m);
	}

	/** T-32: the order behind a signed link token (no e-mail needed, 404 for a bad or expired one). */
	@GetMapping("/public/stores/{storeKey}/orders/lookup")
	public ResponseEntity<ApiResponse<PublicOrderView>> lookup(@PathVariable String storeKey,
			@RequestParam("token") String token,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain) {
		StoreDocument store = storefront.resolve(storeKey, domain);
		OrderDocument order = orders.lookupByToken(store.getId(), token);
		return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
				.body(ApiResponse.success("OK", orders.publicView(order)));
	}
}
