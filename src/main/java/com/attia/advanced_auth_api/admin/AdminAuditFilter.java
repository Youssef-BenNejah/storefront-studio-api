package com.attia.advanced_auth_api.admin;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * V-00: every request an administrator makes under {@code /api/v1/admin} is written to the audit log, reads
 * included (who looked at what, from where, and what came back). Runs after Spring Security, so only requests that
 * were allowed through are recorded; refused ones are the security log's business.
 */
@Component
public class AdminAuditFilter extends OncePerRequestFilter {
	private final ObjectProvider<AuditService> audit;

	/** Looked up lazily so MVC slice tests, which do not have the audit service, can still create the filter. */
	public AdminAuditFilter(ObjectProvider<AuditService> audit) {
		this.audit = audit;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/v1/admin/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		try {
			chain.doFilter(request, response);
		} finally {
			Authentication auth = SecurityContextHolder.getContext().getAuthentication();
			if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser admin) {
				Map<String, Object> meta = new LinkedHashMap<>();
				meta.put("method", request.getMethod());
				meta.put("path", request.getRequestURI());
				meta.put("status", response.getStatus());
				audit.getObject().logEvent("admin", admin.getId(), null, AuditAction.ADMIN_REQUEST, "admin-api", null, meta,
						clientIp(request), request.getHeader("User-Agent"));
			}
		}
	}

	static String clientIp(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
