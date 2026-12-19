package com.attia.advanced_auth_api.customer;

import com.attia.advanced_auth_api.customer.CustomerDtos.CustomerRequest;
import com.attia.advanced_auth_api.customer.CustomerDtos.CustomerView;
import com.attia.advanced_auth_api.customer.CustomerDtos.EmailRequest;
import com.attia.advanced_auth_api.customer.CustomerDtos.OrderRef;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.AuditService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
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

/** O-01 … O-08 (BACKEND-API.md section 5.O). */
@Service
@Slf4j
public class CustomerService {
	public static final Set<String> SORT_FIELDS = Set.of("createdAt", "name", "email", "totalSpent", "ordersCount",
			"lastOrderAt");
	private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
	private static final Pattern PHONE = Pattern.compile("^[0-9 +().-]{6,20}$");

	private final CustomerRepository customers;
	private final MongoTemplate mongo;
	private final AuditService audit;

	public CustomerService(CustomerRepository customers, MongoTemplate mongo, AuditService audit) {
		this.customers = customers;
		this.mongo = mongo;
		this.audit = audit;
	}

	public Page<CustomerView> list(String storeId, String q, String tag, boolean marketingOnly, Pageable pageable) {
		Query query = filter(storeId, q, tag, marketingOnly);
		long total = mongo.count(query, CustomerDocument.class);
		Sort sort = pageable.getSort().isSorted() ? pageable.getSort() : Sort.by(Sort.Direction.DESC, "createdAt");
		List<CustomerView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), sort.and(Sort.by(Sort.Direction.ASC, "id")))), CustomerDocument.class)
				.stream().map(CustomerService::view).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public List<CustomerDocument> listAll(String storeId, String q, String tag, boolean marketingOnly) {
		return mongo.find(Query.of(filter(storeId, q, tag, marketingOnly)).with(Sort.by("createdAt")).limit(10_000),
				CustomerDocument.class);
	}

	private Query filter(String storeId, String q, String tag, boolean marketingOnly) {
		List<Criteria> all = new ArrayList<>();
		all.add(Criteria.where("storeId").is(storeId));
		all.add(Criteria.where("anonymisedAt").is(null));
		if (q != null && !q.isBlank()) {
			Pattern pattern = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("name").regex(pattern),
					Criteria.where("email").regex(pattern), Criteria.where("phone").regex(pattern)));
		}
		if (tag != null && !tag.isBlank()) {
			all.add(Criteria.where("tags").is(tag.trim().toLowerCase(Locale.ROOT)));
		}
		if (marketingOnly) {
			all.add(Criteria.where("marketingOptIn").is(true));
		}
		return new Query(new Criteria().andOperator(all));
	}

	public CustomerDocument get(String storeId, String customerId) {
		if (customerId == null || !ObjectId.isValid(customerId)) {
			throw notFound();
		}
		return customers.findByStoreIdAndIdAndAnonymisedAtIsNull(storeId, customerId)
				.orElseThrow(CustomerService::notFound);
	}

	public CustomerDocument create(String storeId, CustomerRequest request) {
		CustomerDocument customer = new CustomerDocument();
		customer.setStoreId(storeId);
		apply(customer, request, true);
		return save(customer);
	}

	public CustomerDocument update(String storeId, String customerId, CustomerRequest request) {
		CustomerDocument customer = get(storeId, customerId);
		apply(customer, request, false);
		return save(customer);
	}

	/** GDPR erase: personal data goes, the id and the order totals stay so reports still add up. */
	public void erase(String storeId, String userId, String customerId, String ip, String agent) {
		CustomerDocument customer = get(storeId, customerId);
		// the login of a linked shopper account goes with the customer row
		mongo.updateMulti(Query.query(Criteria.where("storeId").is(storeId).and("customerId").is(customer.getId())),
				new org.springframework.data.mongodb.core.query.Update()
						.set("email", PiiEraser.erasedEmail(customer.getId())).set("name", PiiEraser.NAME)
						.unset("phone").set("addresses", new ArrayList<>()).set("marketingOptIn", false)
						.set("locked", true).set("anonymisedAt", Instant.now()), "shoppers");
		PiiEraser.eraseTraces(mongo, storeId, customer.getShopperId(), customer.getEmail());
		PiiEraser.eraseCustomer(mongo, storeId, customer.getId());
		audit.logStore(userId, storeId, customer.getId(), AuditAction.CUSTOMER_ERASED, ip, agent);
	}

	public Page<OrderRef> orders(String storeId, String customerId, Pageable pageable) {
		CustomerDocument customer = get(storeId, customerId);
		return orderPage(new Query(Criteria.where("storeId").is(storeId).and("customerId").is(customer.getId())),
				pageable);
	}

	/** Orders that used a discount code (P-07); reads the {@code orders} collection phase 3 will fill. */
	public Page<OrderRef> ordersByCoupon(String storeId, String code, Pageable pageable) {
		return orderPage(new Query(Criteria.where("storeId").is(storeId).and("coupon").is(code)), pageable);
	}

	private Page<OrderRef> orderPage(Query query, Pageable pageable) {
		long total = mongo.count(query, "orders");
		List<OrderRef> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "placedAt"))), org.bson.Document.class, "orders")
				.stream().map(CustomerService::orderRef).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	private static OrderRef orderRef(org.bson.Document d) {
		Object total = d.get("total");
		BigDecimal amount = total instanceof org.bson.types.Decimal128 dec ? dec.bigDecimalValue()
				: total instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO;
		Object placed = d.get("placedAt");
		return new OrderRef(String.valueOf(d.get("_id")), d.getString("number"), d.getString("status"), amount,
				d.getString("customerName"), placed instanceof Date date ? date.toInstant() : null);
	}

	/** O-08: queued and logged only; no mail is sent in this build. */
	public void queueEmail(String storeId, String userId, String customerId, EmailRequest request) {
		CustomerDocument customer = get(storeId, customerId);
		Issues issues = new Issues();
		String subject = request.getSubject() == null ? "" : request.getSubject().trim();
		String body = request.getBody() == null ? "" : request.getBody().trim();
		if (subject.isEmpty() || subject.length() > 150) {
			issues.add("subject", "1 to 150 characters");
		}
		if (body.isEmpty() || body.length() > 5000) {
			issues.add("body", "1 to 5000 characters");
		}
		issues.throwIfAny();
		log.info("Simulated customer e-mail queued: store={} customer={} by={} subject={} bytes={}", storeId,
				customer.getId(), userId, subject, body.getBytes(StandardCharsets.UTF_8).length);
	}

	private void apply(CustomerDocument c, CustomerRequest r, boolean creating) {
		Issues issues = new Issues();
		if (creating || r.getName() != null) {
			String name = r.getName() == null ? "" : r.getName().trim();
			if (name.length() < 2 || name.length() > 80) {
				issues.add("name", "must be between 2 and 80 characters");
			}
			c.setName(name);
		}
		if (creating || r.getEmail() != null) {
			String email = r.getEmail() == null ? "" : r.getEmail().trim().toLowerCase(Locale.ROOT);
			if (!EMAIL.matcher(email).matches() || email.length() > 254) {
				issues.add("email", "must be a valid e-mail address");
			}
			c.setEmail(email);
		}
		if (r.getPhone() != null) {
			String phone = r.getPhone().trim();
			if (!phone.isEmpty() && !PHONE.matcher(phone).matches()) {
				issues.add("phone", "6 to 20 digits, spaces or + - ( )");
			}
			c.setPhone(phone.isEmpty() ? null : phone);
		}
		if (r.getAddress() != null) {
			if (r.getAddress().length() > 300) {
				issues.add("address", "at most 300 characters");
			}
			c.setAddress(r.getAddress().trim().isEmpty() ? null : r.getAddress().trim());
		}
		if (r.getNotes() != null) {
			if (r.getNotes().length() > 2000) {
				issues.add("notes", "at most 2000 characters");
			}
			c.setNotes(r.getNotes().trim().isEmpty() ? null : r.getNotes().trim());
		}
		if (r.getTags() != null) {
			LinkedHashSet<String> tags = new LinkedHashSet<>();
			for (String tag : r.getTags()) {
				String clean = tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT);
				if (!clean.isEmpty()) {
					tags.add(clean);
				}
			}
			if (tags.size() > 20 || tags.stream().anyMatch(t -> t.length() > 30)) {
				issues.add("tags", "at most 20 tags of at most 30 characters");
			}
			c.setTags(new ArrayList<>(tags));
		}
		if (r.getMarketingOptIn() != null) {
			c.setMarketingOptIn(r.getMarketingOptIn());
		}
		issues.throwIfAny();
	}

	private CustomerDocument save(CustomerDocument customer) {
		try {
			return customers.save(customer);
		} catch (DuplicateKeyException ex) {
			throw Issues.conflict(ErrorCode.EMAIL_TAKEN, "email", "A customer with this e-mail already exists");
		}
	}

	public static CustomerView view(CustomerDocument c) {
		BigDecimal spent = c.getTotalSpent() == null ? BigDecimal.ZERO : c.getTotalSpent();
		BigDecimal aov = c.getOrdersCount() == 0 ? BigDecimal.ZERO
				: spent.divide(BigDecimal.valueOf(c.getOrdersCount()), 2, RoundingMode.HALF_UP);
		return new CustomerView(c.getId(), c.getName(), c.getEmail(), c.getPhone(), c.getAddress(), c.getNotes(),
				c.getTags(), c.isMarketingOptIn(), c.getOrdersCount(), spent, aov, c.getLastOrderAt(),
				c.getCreatedAt());
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Customer not found");
	}
}
