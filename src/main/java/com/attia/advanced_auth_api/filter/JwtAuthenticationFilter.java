package com.attia.advanced_auth_api.filter;

import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.service.TokenBlacklistService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import com.attia.advanced_auth_api.util.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
	private final JwtTokenProvider jwtTokenProvider;
	private final TokenBlacklistService tokenBlacklistService;

	public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider, TokenBlacklistService tokenBlacklistService) {
		this.jwtTokenProvider = jwtTokenProvider;
		this.tokenBlacklistService = tokenBlacklistService;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		String header = request.getHeader("Authorization");
		if (header != null && header.startsWith("Bearer ")) {
			String token = header.substring(7);
			if (jwtTokenProvider.isValid(token)
					&& !tokenBlacklistService.isBlacklisted(token)
					&& SecurityContextHolder.getContext().getAuthentication() == null) {
				Claims claims = jwtTokenProvider.parseClaims(token);
				// a shopper token has another type and an audience: it is never a platform session (BACKEND-API.md 9.3)
				boolean platformToken = "access".equals(claims.get("type", String.class))
						&& (claims.getAudience() == null || claims.getAudience().isEmpty());
				String impersonatedBy = claims.get("imp", String.class);
				String impersonatedStore = claims.get("impStore", String.class);
				if (platformToken && (impersonatedBy == null || impersonationAllowed(request, impersonatedStore))) {
					String roleValue = claims.get("role", String.class);
					Role role = Role.USER;
					if (roleValue != null) {
						try {
							role = Role.valueOf(roleValue);
						} catch (IllegalArgumentException ignored) {
							role = Role.USER;
						}
					}
					AuthenticatedUser principal = AuthenticatedUser.builder()
							.id(claims.getSubject())
							.email(claims.get("email", String.class))
							.role(role)
							.impersonatedBy(impersonatedBy)
							.impersonatedStoreId(impersonatedStore)
							.build();
					UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
							principal,
							null,
							List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
					SecurityContextHolder.getContext().setAuthentication(authentication);
				}
			}
		}
		filterChain.doFilter(request, response);
	}

	/**
	 * V-06: an impersonation token only reaches its own store (never the platform account, the team, the security
	 * settings, the credentials or the store's deletion).
	 */
	static boolean impersonationAllowed(HttpServletRequest request, String storeId) {
		if (storeId == null) {
			return false;
		}
		String path = request.getRequestURI();
		if ("/api/v1/auth/me".equals(path) || "/api/v1/auth/logout".equals(path)) {
			return true;
		}
		String base = "/api/v1/stores/" + storeId;
		if (!path.equals(base) && !path.startsWith(base + "/")) {
			return false;
		}
		boolean sensitive = path.startsWith(base + "/security") || path.startsWith(base + "/team")
				|| path.startsWith(base + "/credentials");
		boolean deletesStore = path.equals(base) && "DELETE".equalsIgnoreCase(request.getMethod());
		return !sensitive && !deletesStore;
	}
}
