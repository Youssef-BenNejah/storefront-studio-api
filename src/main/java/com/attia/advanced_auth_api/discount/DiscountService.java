package com.attia.advanced_auth_api.discount;

import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.DiscountRepository;
import com.attia.advanced_auth_api.discount.DiscountDtos.DiscountRequest;
import com.attia.advanced_auth_api.discount.DiscountDtos.DiscountView;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.AuditService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** P-01 … P-06 (BACKEND-API.md section 5.P). */
@Service
public class DiscountService {
	public static final Set<String> SORT_FIELDS = Set.of("createdAt", "code", "used", "expiresAt", "value");
	private static final Pattern CODE = Pattern.compile("^[A-Z0-9_-]{3,24}$");
	private static final Set<String> TYPES = Set.of("percentage", "fixed", "shipping");
	private static final BigDecimal MAX_VALUE = new BigDecimal("9999999.99");

	private final DiscountRepository discounts;
	private final MongoTemplate mongo;
	private final AuditService audit;

	public DiscountService(DiscountRepository discounts, MongoTemplate mongo, AuditService audit) {
		this.discounts = discounts;
		this.mongo = mongo;
		this.audit = audit;
	}

	public Page<DiscountView> list(String storeId, Boolean active, Boolean expired, String q, Pageable pageable) {
		List<Criteria> all = new ArrayList<>();
		all.add(Criteria.where("storeId").is(storeId));
		if (active != null) {
			all.add(Criteria.where("active").is(active));
		}
		Instant now = Instant.now();
		if (Boolean.TRUE.equals(expired)) {
			all.add(Criteria.where("expiresAt").ne(null).lt(now));
		} else if (Boolean.FALSE.equals(expired)) {
			all.add(new Criteria().orOperator(Criteria.where("expiresAt").is(null),
					Criteria.where("expiresAt").gte(now)));
		}
		if (q != null && !q.isBlank()) {
			all.add(Criteria.where("code").regex(Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE)));
		}
		Query query = new Query(new Criteria().andOperator(all));
		long total = mongo.count(query, DiscountDocument.class);
		Sort sort = pageable.getSort().isSorted() ? pageable.getSort() : Sort.by(Sort.Direction.DESC, "createdAt");
		List<DiscountView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), sort.and(Sort.by(Sort.Direction.ASC, "id")))), DiscountDocument.class)
				.stream().map(DiscountService::view).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public DiscountDocument get(String storeId, String discountId) {
		if (discountId == null || !ObjectId.isValid(discountId)) {
			throw notFound();
		}
		return discounts.findByStoreIdAndId(storeId, discountId).orElseThrow(DiscountService::notFound);
	}

	public DiscountDocument create(String storeId, String userId, DiscountRequest request, String ip, String agent) {
		DiscountDocument discount = new DiscountDocument();
		discount.setStoreId(storeId);
		apply(storeId, discount, request, true);
		DiscountDocument saved = save(discount);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.DISCOUNT_CREATED, ip, agent);
		return saved;
	}

	public DiscountDocument update(String storeId, String userId, String discountId, DiscountRequest request,
			String ip, String agent) {
		DiscountDocument discount = get(storeId, discountId);
		apply(storeId, discount, request, false);
		DiscountDocument saved = save(discount);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.DISCOUNT_UPDATED, ip, agent);
		return saved;
	}

	public DiscountDocument setActive(String storeId, String userId, String discountId, Boolean active, String ip,
			String agent) {
		if (active == null) {
			throw new Issues().add("active", "true or false is required").asException();
		}
		DiscountDocument discount = get(storeId, discountId);
		discount.setActive(active);
		DiscountDocument saved = discounts.save(discount);
		audit.logStore(userId, storeId, saved.getId(), AuditAction.DISCOUNT_UPDATED, ip, agent);
		return saved;
	}

	public void delete(String storeId, String userId, String discountId, String ip, String agent) {
		DiscountDocument discount = get(storeId, discountId);
		discounts.delete(discount);
		audit.logStore(userId, storeId, discountId, AuditAction.DISCOUNT_DELETED, ip, agent);
	}

	/** Validates the request against BACKEND-API.md section 8 and copies it onto {@code d}. */
	private void apply(String storeId, DiscountDocument d, DiscountRequest r, boolean creating) {
		Issues issues = new Issues();
		String code = r.getCode() == null ? "" : r.getCode().trim().toUpperCase(Locale.ROOT);
		if (!CODE.matcher(code).matches()) {
			issues.add("code", "3 to 24 letters, digits, dash or underscore");
		}
		if (r.getType() == null || !TYPES.contains(r.getType())) {
			issues.add("type", "must be percentage, fixed or shipping");
		}
		BigDecimal value = r.getValue() == null ? BigDecimal.ZERO : r.getValue().setScale(2, RoundingMode.HALF_UP);
		if ("percentage".equals(r.getType()) && (value.compareTo(BigDecimal.ONE) < 0
				|| value.compareTo(BigDecimal.valueOf(100)) > 0)) {
			issues.add("value", "a percentage must be between 1 and 100");
		}
		if ("fixed".equals(r.getType()) && (value.signum() <= 0 || value.compareTo(MAX_VALUE) > 0)) {
			issues.add("value", "a fixed amount must be greater than 0");
		}
		if ("shipping".equals(r.getType())) {
			value = BigDecimal.ZERO.setScale(2);
		}
		BigDecimal minimum = r.getMinimum() == null ? BigDecimal.ZERO.setScale(2)
				: r.getMinimum().setScale(2, RoundingMode.HALF_UP);
		if (minimum.signum() < 0 || minimum.compareTo(MAX_VALUE) > 0) {
			issues.add("minimum", "must be 0 or more");
		}
		int usageLimit = r.getUsageLimit() == null ? 0 : r.getUsageLimit();
		if (usageLimit < 0 || usageLimit > 10_000_000) {
			issues.add("usageLimit", "must be 0 (unlimited) or more");
		}
		Instant expiresAt = r.getExpiresAt();
		boolean expiryChanged = creating || (expiresAt == null ? d.getExpiresAt() != null
				: !expiresAt.equals(d.getExpiresAt()));
		if (expiresAt != null && expiryChanged && !expiresAt.isAfter(Instant.now())) {
			issues.add("expiresAt", "must be in the future");
		}
		issues.throwIfAny();
		d.setCode(code);
		d.setType(r.getType());
		d.setValue(value);
		d.setMinimum(minimum);
		d.setExpiresAt(expiresAt);
		d.setUsageLimit(usageLimit);
		if (r.getActive() != null) {
			d.setActive(r.getActive());
		}
		discounts.findByStoreIdAndCode(storeId, code).filter(other -> !other.getId().equals(d.getId()))
				.ifPresent(other -> {
					throw Issues.conflict(ErrorCode.CODE_TAKEN, "code", "This code already exists");
				});
	}

	private DiscountDocument save(DiscountDocument discount) {
		try {
			return discounts.save(discount);
		} catch (DuplicateKeyException ex) {
			throw Issues.conflict(ErrorCode.CODE_TAKEN, "code", "This code already exists");
		}
	}

	public static DiscountView view(DiscountDocument d) {
		boolean expired = d.getExpiresAt() != null && d.getExpiresAt().isBefore(Instant.now());
		return new DiscountView(d.getId(), d.getCode(), d.getType(), d.getValue(), d.getMinimum(), d.getExpiresAt(),
				d.getUsageLimit(), d.getUsed(), d.isActive(), expired, d.getCreatedAt(), d.getUpdatedAt());
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Discount not found");
	}
}
