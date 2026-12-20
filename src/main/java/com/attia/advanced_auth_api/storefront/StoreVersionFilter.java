package com.attia.advanced_auth_api.storefront;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bumps a store's public-content version after any successful write that can change what shoppers see: merchant
 * writes under {@code /api/v1/stores/{id}/...} and shopper reviews (they move ratings). Orders are left out on
 * purpose: one sale must not flush the whole store's cache; their stock effect shows within the cache TTL.
 * {@link PublicCache} keys its entries by that version, so the next read recomputes.
 */
@Component
public class StoreVersionFilter extends OncePerRequestFilter {
	private static final Pattern ADMIN = Pattern.compile("^/api/v1/stores/([0-9a-fA-F]{24})(/.*)?$");
	private static final Pattern SHOPPER = Pattern
			.compile("^/api/v1/public/stores/([^/]+)/(reviews|products/[^/]+/reviews)(/.*)?$");

	// providers, so web-layer slice tests that do not build the storefront still start
	private final ObjectProvider<PublicCache> cacheProvider;
	private final ObjectProvider<StorefrontService> storefrontProvider;

	public StoreVersionFilter(ObjectProvider<PublicCache> cacheProvider,
			ObjectProvider<StorefrontService> storefrontProvider) {
		this.cacheProvider = cacheProvider;
		this.storefrontProvider = storefrontProvider;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())
				|| "OPTIONS".equals(request.getMethod());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		try {
			chain.doFilter(request, response);
		} finally {
			if (response.getStatus() < 400) {
				bump(request);
			}
		}
	}

	private void bump(HttpServletRequest request) {
		PublicCache cache = cacheProvider.getIfAvailable();
		StorefrontService storefront = storefrontProvider.getIfAvailable();
		if (cache == null || storefront == null) {
			return;
		}
		String path = request.getRequestURI();
		Matcher admin = ADMIN.matcher(path);
		if (admin.matches()) {
			cache.bump(admin.group(1));
			return;
		}
		Matcher shopper = SHOPPER.matcher(path);
		if (shopper.matches()) {
			try {
				cache.bump(storefront.resolve(shopper.group(1), request.getHeader("X-Store-Domain")).getId());
			} catch (RuntimeException ex) {
				// unknown store: nothing was cached for it
			}
		}
	}
}
