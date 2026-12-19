package com.attia.advanced_auth_api.account;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * B-07: the GDPR export of the signed-in platform account. Built synchronously (the data of one person is small);
 * secrets, password hash and token hashes are never part of it. An impersonation token cannot export.
 */
@RestController
@RequestMapping("/api/v1/account")
public class AccountExportController {
	private final UserRepository users;
	private final MongoTemplate mongo;
	private final AuditService audit;

	public AccountExportController(UserRepository users, MongoTemplate mongo, AuditService audit) {
		this.users = users;
		this.mongo = mongo;
		this.audit = audit;
	}

	@GetMapping("/export")
	public ResponseEntity<ApiResponse<Map<String, Object>>> export(Authentication auth, HttpServletRequest request) {
		AuthenticatedUser me = (AuthenticatedUser) auth.getPrincipal();
		if (me.isImpersonation()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Not available while impersonating");
		}
		UserDocument u = users.findById(me.getId()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
				ErrorCode.NOT_FOUND, "Account not found"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("exportedAt", Instant.now());
		Map<String, Object> profile = new LinkedHashMap<>();
		profile.put("id", u.getId());
		profile.put("email", u.getEmail());
		profile.put("fullName", u.getFullName());
		profile.put("role", u.getRole());
		profile.put("emailVerified", u.isEmailVerified());
		profile.put("twoFactorEnabled", u.isTwoFactorEnabled());
		profile.put("createdAt", u.getCreatedAt());
		out.put("profile", profile);
		out.put("memberships", mongo.find(Query.query(Criteria.where("userId").is(u.getId())), Document.class,
				"store_members").stream().map(m -> Map.of("storeId", String.valueOf(m.get("storeId")), "role",
						String.valueOf(m.get("role")), "createdAt", String.valueOf(m.get("createdAt")))).toList());
		out.put("ownedStores", mongo.find(Query.query(Criteria.where("ownerId").is(u.getId())), Document.class,
				"stores").stream().map(s -> Map.of("id", String.valueOf(s.get("_id")), "slug", String.valueOf(s
						.get("slug")), "status", String.valueOf(s.get("status")))).toList());
		out.put("activity", mongo.find(Query.query(Criteria.where("userId").is(u.getId())).with(Sort.by(
				"createdAt").descending()).limit(1000), AuditLogDocument.class).stream().map(a -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("at", a.getCreatedAt());
					m.put("action", a.getAction());
					m.put("ip", a.getIpAddress());
					m.put("userAgent", a.getUserAgent());
					return m;
				}).toList());
		audit.logEvent("user", u.getId(), null, AuditAction.USER_EXPORTED, "user", u.getId(), null,
				request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(ApiResponse.success("OK", out));
	}
}
