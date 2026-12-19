package com.attia.advanced_auth_api.audit;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** S-06: the store's audit trail, newest first. OWNER only. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/audit-log")
public class AuditLogController {
	private static final Set<String> SORT = Set.of("createdAt");
	private final MongoTemplate mongo;
	private final StoreAccessService access;

	public AuditLogController(MongoTemplate mongo, StoreAccessService access) {
		this.mongo = mongo;
		this.access = access;
	}

	public record Entry(String id, String actorId, String actorName, String actorEmail, String action,
			String targetId, String ip, Instant at) {
	}

	@GetMapping
	public ResponseEntity<ApiResponse<PageResponse<Entry>>> list(@PathVariable String storeId,
			@RequestParam(name = "actor", required = false) String actor,
			@RequestParam(name = "action", required = false) String action,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, ((AuthenticatedUser) authentication.getPrincipal()).getId(), StoreRole.OWNER);
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (actor != null && !actor.isBlank()) {
			criteria = criteria.and("userId").is(actor);
		}
		if (action != null && !action.isBlank()) {
			try {
				criteria = criteria.and("action").is(AuditAction.valueOf(action.trim().toUpperCase()).name());
			} catch (IllegalArgumentException ex) {
				throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "action: unknown action");
			}
		}
		Criteria range = Criteria.where("createdAt");
		boolean ranged = false;
		if (from != null && !from.isBlank()) {
			range = range.gte(day(from).atStartOfDay().toInstant(ZoneOffset.UTC));
			ranged = true;
		}
		if (to != null && !to.isBlank()) {
			range = range.lt(day(to).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
			ranged = true;
		}
		if (ranged) {
			criteria = new Criteria().andOperator(criteria, range);
		}
		Pageable pageable = params.toPageable(SORT);
		Query query = Query.query(criteria);
		long total = mongo.count(query, AuditLogDocument.class);
		List<AuditLogDocument> rows = mongo.find(query.with(pageable.getSort().isSorted() ? pageable
				: org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
						org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,
								"createdAt"))), AuditLogDocument.class);
		Map<String, UserDocument> actors = new HashMap<>();
		mongo.find(Query.query(Criteria.where("_id").in(rows.stream().map(AuditLogDocument::getUserId)
				.filter(java.util.Objects::nonNull).collect(Collectors.toSet()))), UserDocument.class)
				.forEach(u -> actors.put(u.getId(), u));
		List<Entry> items = rows.stream().map(r -> {
			UserDocument u = actors.get(r.getUserId());
			return new Entry(r.getId(), r.getUserId(), u == null ? null : u.getFullName(),
					u == null ? null : u.getEmail(), r.getAction().name(), r.getTargetId(), r.getIpAddress(),
					r.getCreatedAt());
		}).toList();
		Page<Entry> page = new PageImpl<>(items, pageable, total);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(page)));
	}

	private static LocalDate day(String value) {
		try {
			return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
		} catch (RuntimeException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "date: must look like 2026-03-01");
		}
	}
}
