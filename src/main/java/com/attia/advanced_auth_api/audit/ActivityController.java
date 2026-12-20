package com.attia.advanced_auth_api.audit;

import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** S-07: a human-readable recent activity feed for every member (the audit log itself stays OWNER only). */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/activity")
public class ActivityController {
	private final MongoTemplate mongo;
	private final StoreAccessService access;

	public ActivityController(MongoTemplate mongo, StoreAccessService access) {
		this.mongo = mongo;
		this.access = access;
	}

	public record Item(String id, String actor, String summary, String action, Instant at) {
	}

	@GetMapping
	public ResponseEntity<ApiResponse<List<Item>>> recent(@PathVariable String storeId,
			@RequestParam(name = "limit", defaultValue = "30") int limit, Authentication authentication) {
		access.require(storeId, ((AuthenticatedUser) authentication.getPrincipal()).getId(), StoreRole.SUPPORT);
		int size = Math.max(1, Math.min(limit, 100));
		List<AuditLogDocument> rows = mongo.find(Query.query(Criteria.where("storeId").is(storeId)).with(Sort.by(
				Sort.Direction.DESC, "createdAt")).limit(size), AuditLogDocument.class);
		Map<String, UserDocument> actors = new HashMap<>();
		mongo.find(Query.query(Criteria.where("_id").in(rows.stream().map(AuditLogDocument::getUserId).filter(
				Objects::nonNull).collect(Collectors.toSet()))), UserDocument.class).forEach(u -> actors.put(u
						.getId(), u));
		List<Item> items = rows.stream().map(r -> {
			UserDocument u = actors.get(r.getUserId());
			String who = u != null ? u.getFullName() : "System";
			String what = r.getAction().name().toLowerCase(Locale.ROOT).replace('_', ' ');
			return new Item(r.getId(), who, who + " · " + what, r.getAction().name(), r.getCreatedAt());
		}).toList();
		return ResponseEntity.ok(ApiResponse.success("OK", items));
	}
}
