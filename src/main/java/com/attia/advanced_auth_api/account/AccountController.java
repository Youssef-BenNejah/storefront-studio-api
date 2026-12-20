package com.attia.advanced_auth_api.account;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** B-01..B-03: the signed-in platform account (profile, rename, delete). */
@RestController
@RequestMapping("/api/v1/account")
public class AccountController {
	private final UserRepository users;
	private final MongoTemplate mongo;
	private final PasswordEncoder encoder;
	private final AuditService audit;

	public AccountController(UserRepository users, MongoTemplate mongo, PasswordEncoder encoder,
			AuditService audit) {
		this.users = users;
		this.mongo = mongo;
		this.encoder = encoder;
		this.audit = audit;
	}

	public record ProfilePatch(String fullName) {
	}

	public record DeleteRequest(String password) {
	}

	private UserDocument current(Authentication auth) {
		AuthenticatedUser me = (AuthenticatedUser) auth.getPrincipal();
		if (me.isImpersonation()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Not available while impersonating");
		}
		return users.findById(me.getId()).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
				ErrorCode.NOT_FOUND, "Account not found"));
	}

	private Map<String, Object> view(UserDocument u) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", u.getId());
		out.put("email", u.getEmail());
		out.put("fullName", u.getFullName());
		out.put("role", u.getRole());
		out.put("emailVerified", u.isEmailVerified());
		out.put("twoFactorEnabled", u.isTwoFactorEnabled());
		out.put("createdAt", u.getCreatedAt());
		out.put("ownedStores", mongo.count(Query.query(Criteria.where("ownerId").is(u.getId()).and("status").ne(
				"deleted")), "stores"));
		return out;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<Map<String, Object>>> get(Authentication auth) {
		return ResponseEntity.ok(ApiResponse.success("OK", view(current(auth))));
	}

	@PatchMapping
	public ResponseEntity<ApiResponse<Map<String, Object>>> patch(@RequestBody ProfilePatch body, Authentication auth,
			HttpServletRequest request) {
		UserDocument u = current(auth);
		String name = body.fullName() == null ? "" : body.fullName().trim();
		if (name.length() < 2 || name.length() > 80) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"fullName: must be 2 to 80 characters");
		}
		u.setFullName(name);
		u.setUpdatedAt(Instant.now());
		users.save(u);
		audit.logEvent("user", u.getId(), null, AuditAction.USER_UPDATED, "user", u.getId(), null,
				request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.ok(ApiResponse.success("OK", view(u)));
	}

	/** Blocked while the user still owns a store; asks for the password; removes memberships and sessions. */
	@DeleteMapping
	public ResponseEntity<Void> delete(@RequestBody DeleteRequest body, Authentication auth,
			HttpServletRequest request) {
		UserDocument u = current(auth);
		if (body == null || body.password() == null || !encoder.matches(body.password(), u.getPasswordHash())) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "The password is not correct");
		}
		long owned = mongo.count(Query.query(Criteria.where("ownerId").is(u.getId()).and("status").ne("deleted")),
				"stores");
		if (owned > 0) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
					"Delete or transfer your " + owned + " store(s) first");
		}
		mongo.remove(Query.query(Criteria.where("userId").is(u.getId())), RefreshTokenDocument.class);
		mongo.remove(Query.query(Criteria.where("userId").is(u.getId())), Document.class, "store_members");
		users.deleteById(u.getId());
		audit.logEvent("user", u.getId(), null, AuditAction.USER_DELETED, "user", u.getId(), null,
				request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}
}
