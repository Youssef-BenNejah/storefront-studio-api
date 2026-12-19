package com.attia.advanced_auth_api.shopper;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.config.JwtProperties;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.order.OrderDtos.PublicOrderView;
import com.attia.advanced_auth_api.order.OrderService;
import com.attia.advanced_auth_api.shopper.ShopperAuthService.Session;
import com.attia.advanced_auth_api.shopper.ShopperDtos.AddressRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.AddressView;
import com.attia.advanced_auth_api.shopper.ShopperDtos.AuthView;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ChangePasswordRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.DeleteRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ExportView;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ForgotRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.LoginRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.OrderRow;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ProfilePatch;
import com.attia.advanced_auth_api.shopper.ShopperDtos.RegisterRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ResetRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ShopperView;
import com.attia.advanced_auth_api.shopper.ShopperSession.Principal;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import com.attia.advanced_auth_api.store.StoreDocument;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * U-01 … U-13. The shopper's session is separate from the platform's: its own token audience
 * ({@code shopper:<storeId>}) and its own refresh cookie {@code sf_refresh} scoped to this store's account path.
 */
@RestController
@RequestMapping("/api/v1/public/stores/{storeKey}/account")
public class ShopperController {
	static final String REFRESH_COOKIE = "sf_refresh";
	private static final Set<String> ORDER_SORT = Set.of("placedAt");

	private final StorefrontService storefront;
	private final ShopperAuthService auth;
	private final ShopperAccountService account;
	private final ShopperSession session;
	private final OrderService orders;
	private final AppProperties app;
	private final JwtProperties jwtProperties;

	public ShopperController(StorefrontService storefront, ShopperAuthService auth, ShopperAccountService account,
			ShopperSession session, OrderService orders, AppProperties app, JwtProperties jwtProperties) {
		this.storefront = storefront;
		this.auth = auth;
		this.account = account;
		this.session = session;
		this.orders = orders;
		this.app = app;
		this.jwtProperties = jwtProperties;
	}

	private StoreDocument store(String key, String domain) {
		return storefront.resolve(key, domain);
	}

	private static ResponseEntity<ApiResponse<AuthView>> signedIn(Session s, String message) {
		return ResponseEntity.ok(ApiResponse.success(message, new AuthView(s.accessToken(),
				ShopperAccountService.view(s.shopper()))));
	}

	// ------------------------------------------------------------------ U-01 … U-04

	@PostMapping("/register")
	public ResponseEntity<ApiResponse<ShopperView>> register(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
		ShopperDocument shopper = auth.register(store(storeKey, domain), body, ip(request), agent(request));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Account created",
				ShopperAccountService.view(shopper)));
	}

	@PostMapping("/login")
	public ResponseEntity<ApiResponse<AuthView>> login(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
		Session s = auth.login(store(storeKey, domain), body, ip(request), agent(request));
		setCookie(response, request, s.refreshToken());
		return signedIn(s, "Login successful");
	}

	@PostMapping("/refresh")
	public ResponseEntity<ApiResponse<AuthView>> refresh(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken, HttpServletRequest request,
			HttpServletResponse response) {
		Session s = auth.refresh(store(storeKey, domain), refreshToken, ip(request), agent(request));
		setCookie(response, request, s.refreshToken());
		return signedIn(s, "Token refreshed");
	}

	@PostMapping("/logout")
	public ResponseEntity<ApiResponse<Void>> logout(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken, HttpServletRequest request,
			HttpServletResponse response) {
		store(storeKey, domain);
		auth.logout(ShopperSession.bearer(request), refreshToken);
		clearCookie(response, request);
		return ResponseEntity.ok(ApiResponse.success("Logged out", null));
	}

	// ------------------------------------------------------------------ U-05 / U-06

	@GetMapping("/me")
	public ResponseEntity<ApiResponse<ShopperView>> me(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", account.me(store.getId(), p.shopperId())));
	}

	@PatchMapping("/me")
	public ResponseEntity<ApiResponse<ShopperView>> patch(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody ProfilePatch body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", account.patch(store.getId(), p.shopperId(), body)));
	}

	// ------------------------------------------------------------------ U-07 / U-08

	@PostMapping("/forgot-password")
	public ResponseEntity<ApiResponse<Void>> forgot(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody ForgotRequest body) {
		auth.forgotPassword(store(storeKey, domain), body.email());
		return ResponseEntity.status(HttpStatus.ACCEPTED)
				.body(ApiResponse.success("If the account exists, a reset link has been sent", null));
	}

	@PostMapping("/reset-password")
	public ResponseEntity<Void> reset(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody ResetRequest body, HttpServletRequest request) {
		auth.resetPassword(store(storeKey, domain), body.token(), body.newPassword(), ip(request), agent(request));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/change-password")
	public ResponseEntity<Void> change(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
			@Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		auth.changePassword(store, p.shopperId(), body, refreshToken, ip(request), agent(request));
		return ResponseEntity.noContent().build();
	}

	// ------------------------------------------------------------------ U-09 / U-10

	@GetMapping("/orders")
	public ResponseEntity<ApiResponse<PageResponse<OrderRow>>> orders(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, PageRequestParams params,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(account.orders(store.getId(),
				p.shopperId(), params.toPageable(ORDER_SORT)))));
	}

	@GetMapping("/orders/{number}")
	public ResponseEntity<ApiResponse<PublicOrderView>> order(@PathVariable String storeKey,
			@PathVariable String number, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", orders.publicView(account.order(store.getId(),
				p.shopperId(), number))));
	}

	// ------------------------------------------------------------------ U-11

	@GetMapping("/addresses")
	public ResponseEntity<ApiResponse<List<AddressView>>> addresses(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", account.addresses(store.getId(), p.shopperId())));
	}

	@PostMapping("/addresses")
	public ResponseEntity<ApiResponse<AddressView>> addAddress(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody AddressRequest body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Address saved",
				account.addAddress(store.getId(), p.shopperId(), body)));
	}

	@PutMapping("/addresses/{addressId}")
	public ResponseEntity<ApiResponse<AddressView>> updateAddress(@PathVariable String storeKey,
			@PathVariable String addressId, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody AddressRequest body, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("Address saved",
				account.updateAddress(store.getId(), p.shopperId(), addressId, body)));
	}

	@DeleteMapping("/addresses/{addressId}")
	public ResponseEntity<Void> deleteAddress(@PathVariable String storeKey, @PathVariable String addressId,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		account.deleteAddress(store.getId(), p.shopperId(), addressId);
		return ResponseEntity.noContent().build();
	}

	@PatchMapping("/addresses/{addressId}/default")
	public ResponseEntity<ApiResponse<AddressView>> makeDefault(@PathVariable String storeKey,
			@PathVariable String addressId, @RequestHeader(name = "X-Store-Domain", required = false) String domain,
			HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok(ApiResponse.success("OK", account.makeDefault(store.getId(), p.shopperId(),
				addressId)));
	}

	// ------------------------------------------------------------------ U-12 / U-13

	@DeleteMapping("/me")
	public ResponseEntity<Void> erase(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@Valid @RequestBody DeleteRequest body, HttpServletRequest request, HttpServletResponse response) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		account.erase(store.getId(), p.shopperId(), body.password(), ip(request), agent(request));
		auth.logout(ShopperSession.bearer(request), null);
		clearCookie(response, request);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/export")
	public ResponseEntity<ApiResponse<ExportView>> export(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain, HttpServletRequest request) {
		StoreDocument store = store(storeKey, domain);
		Principal p = session.require(request, store);
		return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"my-data.json\"")
				.body(ApiResponse.success("OK", account.export(store.getId(), p.shopperId(), ip(request),
						agent(request))));
	}

	// ------------------------------------------------------------------ cookies

	/** {@code sf_refresh}: HttpOnly, SameSite=Strict, scoped to this store's account path (as the caller wrote it). */
	private void setCookie(HttpServletResponse response, HttpServletRequest request, String token) {
		response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, token,
				Duration.ofMillis(jwtProperties.getRefreshTokenExpiry())).toString());
	}

	private void clearCookie(HttpServletResponse response, HttpServletRequest request) {
		response.addHeader(HttpHeaders.SET_COOKIE, cookie(request, "", Duration.ZERO).toString());
	}

	private ResponseCookie cookie(HttpServletRequest request, String value, Duration maxAge) {
		String uri = request.getRequestURI();
		String path = uri.substring(0, uri.indexOf("/account") + "/account".length());
		return ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true).secure(!app.isDev()).sameSite("Strict")
				.path(path).maxAge(maxAge).build();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}

	private static String agent(HttpServletRequest request) {
		return request.getHeader("User-Agent");
	}
}
