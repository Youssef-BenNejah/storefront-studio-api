package com.attia.advanced_auth_api.order;

import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.DiscountRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductRepository;
import com.attia.advanced_auth_api.catalog.StockMovementDocument;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.customer.CustomerRepository;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.domain.StoreLinks;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.notification.NotificationService;
import com.attia.advanced_auth_api.order.OrderDtos.AddressView;
import com.attia.advanced_auth_api.order.OrderDtos.BulkFailure;
import com.attia.advanced_auth_api.order.OrderDtos.BulkRequest;
import com.attia.advanced_auth_api.order.OrderDtos.BulkResult;
import com.attia.advanced_auth_api.order.OrderDtos.CustomerSummary;
import com.attia.advanced_auth_api.order.OrderDtos.LineRequest;
import com.attia.advanced_auth_api.order.OrderDtos.LineView;
import com.attia.advanced_auth_api.order.OrderDtos.NoteRequest;
import com.attia.advanced_auth_api.order.OrderDtos.OrderFilter;
import com.attia.advanced_auth_api.order.OrderDtos.OrderPage;
import com.attia.advanced_auth_api.order.OrderDtos.OrderPatchRequest;
import com.attia.advanced_auth_api.order.OrderDtos.OrderStats;
import com.attia.advanced_auth_api.order.OrderDtos.OrderView;
import com.attia.advanced_auth_api.order.OrderDtos.PaymentView;
import com.attia.advanced_auth_api.order.OrderDtos.PlaceOrderRequest;
import com.attia.advanced_auth_api.order.OrderDtos.PlacedOrder;
import com.attia.advanced_auth_api.order.OrderDtos.PublicOrderView;
import com.attia.advanced_auth_api.order.OrderDtos.RefundRequest;
import com.attia.advanced_auth_api.order.OrderDtos.StatusRequest;
import com.attia.advanced_auth_api.order.OrderDtos.TimelineView;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.store.IdempotencyRecord;
import com.attia.advanced_auth_api.store.IdempotencyRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.ComparisonOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Checkout and the order desk (BACKEND-API.md T-30, T-31, T-33 and L-01 … L-13). Money is recomputed here from the
 * catalogue; the client only says what it wants to buy.
 */
@Service
@Slf4j
public class OrderService {
	public static final Set<String> SORT_FIELDS = Set.of("createdAt", "total", "number");
	static final String SCOPE = "order";
	private static final long FIRST_NUMBER = 1049;
	private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
	private static final Pattern PHONE = Pattern.compile("^[0-9 +().-]{6,20}$");
	private static final Set<String> DELIVERIES = Set.of("standard", "pickup");
	private static final Set<String> PAYMENT_STATUSES = Set.of("pending", "paid", "refunded");
	private static final Map<String, Set<String>> TRANSITIONS = Map.of(
			OrderDocument.PENDING, Set.of(OrderDocument.CONFIRMED, OrderDocument.CANCELLED),
			OrderDocument.CONFIRMED, Set.of(OrderDocument.SHIPPED, OrderDocument.CANCELLED),
			OrderDocument.SHIPPED, Set.of(OrderDocument.DELIVERED),
			OrderDocument.DELIVERED, Set.of(),
			OrderDocument.CANCELLED, Set.of());
	private static final List<String> STATUS_ORDER = List.of("pending", "confirmed", "shipped", "delivered",
			"cancelled");
	private static final int MAX_BULK = 100;

	private final NotificationService notifications;
	private final OrderRepository orders;
	private final ProductRepository products;
	private final DiscountRepository discounts;
	private final CustomerRepository customers;
	private final IdempotencyRepository idempotency;
	private final PricingService pricing;
	private final MongoTemplate mongo;
	private final MailService mail;
	private final AuditService audit;
	private final MediaService media;
	private final StoreLinks links;
	private final ObjectMapper mapper;
	private final com.attia.advanced_auth_api.util.AppSecrets secrets;

	private com.attia.advanced_auth_api.webhook.WebhookService webhooks;

	/** Outbound webhooks (R-30); optional so the service also works without the webhook module. */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	void setWebhooks(com.attia.advanced_auth_api.webhook.WebhookService webhooks) {
		this.webhooks = webhooks;
	}

	private void emit(String storeId, String type, java.util.Map<String, Object> data) {
		if (webhooks != null) {
			webhooks.emit(storeId, type, data);
		}
	}

	public OrderService(OrderRepository orders, ProductRepository products, DiscountRepository discounts,
			CustomerRepository customers, IdempotencyRepository idempotency, PricingService pricing,
			MongoTemplate mongo, MailService mail, AuditService audit, MediaService media, StoreLinks links,
			ObjectMapper mapper, NotificationService notifications,
			com.attia.advanced_auth_api.util.AppSecrets secrets) {
		this.secrets = secrets;
		this.notifications = notifications;
		this.orders = orders;
		this.products = products;
		this.discounts = discounts;
		this.customers = customers;
		this.idempotency = idempotency;
		this.pricing = pricing;
		this.mongo = mongo;
		this.mail = mail;
		this.audit = audit;
		this.media = media;
		this.links = links;
		this.mapper = mapper;
	}

	/** The saved order and whether an earlier request with the same Idempotency-Key produced it. */
	public record Placed(OrderDocument order, boolean replayed) {
	}

	// ------------------------------------------------------------------ T-30 / L-03 place

	/**
	 * @param admin   true for L-03 (staff): terms need not be accepted and the order is marked as admin-sourced
	 * @param actorId the staff user, {@code null} for shoppers
	 */
	public Placed place(StoreDocument store, PlaceOrderRequest request, String idempotencyKey, boolean admin,
			String actorId, String ip, String agent) {
		if (request == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Request body is required");
		}
		if (!admin && (idempotencyKey == null || idempotencyKey.isBlank())) {
			throw new Issues().add("Idempotency-Key", "this header is required").asException();
		}
		if (idempotencyKey != null && idempotencyKey.length() > 100) {
			throw new Issues().add("Idempotency-Key", "at most 100 characters").asException();
		}
		StoreDocument.Settings settings = store.getSettings();
		Cleaned in = clean(store, settings, request, admin);
		String hash = hash(request);
		String claimOwner = "store:" + store.getId();
		boolean claimed = false;
		if (idempotencyKey != null && !idempotencyKey.isBlank()) {
			try {
				idempotency.save(IdempotencyRecord.builder().userId(claimOwner).key(idempotencyKey).scope(SCOPE)
						.requestHash(hash).createdAt(Instant.now()).build());
				claimed = true;
			} catch (DuplicateKeyException ex) {
				return replay(store, claimOwner, idempotencyKey, hash);
			}
		}
		try {
			OrderDocument order = placeNew(store, settings, in, request, idempotencyKey, admin, actorId);
			if (claimed) {
				mongo.updateFirst(Query.query(Criteria.where("userId").is(claimOwner).and("scope").is(SCOPE)
						.and("key").is(idempotencyKey)), new Update().set("resourceId", order.getId()),
						IdempotencyRecord.class);
			}
			if (admin) {
				audit.logStore(actorId, store.getId(), order.getId(), AuditAction.ORDER_CREATED, ip, agent);
			}
			return new Placed(order, false);
		} catch (RuntimeException ex) {
			if (claimed) {
				idempotency.findByUserIdAndKeyAndScope(claimOwner, idempotencyKey, SCOPE)
						.ifPresent(idempotency::delete);
			}
			throw ex;
		}
	}

	private Placed replay(StoreDocument store, String owner, String key, String hash) {
		IdempotencyRecord previous = idempotency.findByUserIdAndKeyAndScope(owner, key, SCOPE).orElseThrow(
				() -> new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "Retry this request"));
		if (!hash.equals(previous.getRequestHash())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.IDEMPOTENCY_KEY_REUSED,
					"This Idempotency-Key was already used with a different request body");
		}
		if (previous.getResourceId() == null) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
					"The first request with this Idempotency-Key is still being processed");
		}
		OrderDocument order = orders.findByStoreIdAndId(store.getId(), previous.getResourceId()).orElseThrow(
				() -> new ApiException(HttpStatus.GONE, ErrorCode.GONE, "The order of this request no longer exists"));
		return new Placed(order, true);
	}

	/** Validated, normalised input. */
	private record Cleaned(String name, String email, String phone, String address, String city, String postalCode,
			String country, String payment, String delivery, String couponCode, String notes,
			List<LineRequest> lines) {
		boolean pickup() {
			return "pickup".equals(delivery);
		}
	}

	private Cleaned clean(StoreDocument store, StoreDocument.Settings settings, PlaceOrderRequest r, boolean admin) {
		Issues issues = new Issues();
		String name = trim(r.getName());
		if (name.length() < 2 || name.length() > 80) {
			issues.add("name", "must be between 2 and 80 characters");
		}
		String email = trim(r.getEmail()).toLowerCase(Locale.ROOT);
		if (!EMAIL.matcher(email).matches() || email.length() > 254) {
			issues.add("email", "must be a valid e-mail address");
		}
		String phone = trim(r.getPhone());
		if (!PHONE.matcher(phone).matches()) {
			issues.add("phone", "6 to 20 digits, spaces or + - ( )");
		}
		String delivery = r.getDelivery() == null ? "standard" : r.getDelivery().trim().toLowerCase(Locale.ROOT);
		if (!DELIVERIES.contains(delivery)) {
			issues.add("delivery", "must be standard or pickup");
		}
		boolean pickup = "pickup".equals(delivery);
		String address = trim(r.getAddress());
		String city = trim(r.getCity());
		String postal = trim(r.getPostalCode());
		if (!pickup) {
			if (address.length() < 3 || address.length() > 200) {
				issues.add("address", "must be between 3 and 200 characters");
			}
			if (city.length() < 2 || city.length() > 80) {
				issues.add("city", "must be between 2 and 80 characters");
			}
			if (postal.length() < 2 || postal.length() > 20) {
				issues.add("postalCode", "must be between 2 and 20 characters");
			}
		} else if (address.length() > 200 || city.length() > 80 || postal.length() > 20) {
			issues.add("address", "is too long");
		}
		String country = trim(r.getCountry());
		if (country.length() > 60) {
			issues.add("country", "at most 60 characters");
		}
		if (country.isEmpty() && store.getIdentity() != null && store.getIdentity().getCountry() != null) {
			country = store.getIdentity().getCountry();
		}
		String notes = trim(r.getNotes());
		if (notes.length() > 500) {
			issues.add("notes", "at most 500 characters");
		}
		String coupon = trim(r.getCouponCode()).toUpperCase(Locale.ROOT);
		if (coupon.length() > 24) {
			issues.add("couponCode", "at most 24 characters");
		}
		List<LineRequest> lines = r.getLines() == null ? List.of() : r.getLines();
		if (lines.isEmpty() || lines.size() > 50) {
			issues.add("lines", "send between 1 and 50 lines");
		}
		for (int i = 0; i < lines.size(); i++) {
			LineRequest line = lines.get(i);
			if (line == null || line.getQuantity() == null || line.getQuantity() < 1 || line.getQuantity() > 99) {
				issues.add("lines[" + i + "].quantity", "must be between 1 and 99");
			}
			if (line == null || line.getProductId() == null || line.getProductId().isBlank()) {
				issues.add("lines[" + i + "].productId", "is required");
			}
		}
		if (!admin && !Boolean.TRUE.equals(r.getAcceptTerms())) {
			issues.add("acceptTerms", "the terms must be accepted");
		}
		issues.throwIfAny();
		if (pickup && !settings.isPickupEnabled()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.PICKUP_DISABLED,
					"Pickup is not offered by this store");
		}
		String payment = trim(r.getPayment());
		if (!ReferenceData.acceptedPayments(settings.getPaymentMethods()).contains(payment)) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.PAYMENT_METHOD_DISABLED,
					"This payment method is not accepted by the store");
		}
		return new Cleaned(name, email, phone, address, city, postal, country, payment, delivery,
				coupon.isEmpty() ? null : coupon, notes.isEmpty() ? null : notes, lines);
	}

	private OrderDocument placeNew(StoreDocument store, StoreDocument.Settings settings, Cleaned in,
			PlaceOrderRequest request, String idempotencyKey, boolean admin, String actorId) {
		String storeId = store.getId();
		Instant now = Instant.now();
		// 1. resolve products and snapshot the lines
		List<OrderDocument.Line> lines = new ArrayList<>();
		Map<String, Integer> wanted = new LinkedHashMap<>();
		Map<String, ProductDocument> found = new HashMap<>();
		BigDecimal subtotal = BigDecimal.ZERO;
		for (LineRequest line : in.lines()) {
			ProductDocument product = found.get(line.getProductId());
			if (product == null) {
				product = ObjectId.isValid(line.getProductId())
						? products.findByStoreIdAndIdAndDeletedAtIsNull(storeId, line.getProductId()).orElse(null)
						: null;
				if (product == null || !"active".equals(product.getStatus())) {
					throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.PRODUCT_UNAVAILABLE,
							"A product in the cart is no longer available",
							Map.of("productId", String.valueOf(line.getProductId())));
				}
				found.put(product.getId(), product);
			}
			Map<String, String> selections = normaliseSelections(product, line.getSelections());
			lines.add(new OrderDocument.Line(product.getId(), product.getTitle(), product.getPrice(),
					line.getQuantity(), selections, product.getSku(), firstImage(product)));
			wanted.merge(product.getId(), line.getQuantity(), Integer::sum);
			subtotal = subtotal.add(product.getPrice().multiply(BigDecimal.valueOf(line.getQuantity())));
		}
		// 2. coupon and totals (never from the client)
		DiscountDocument coupon = null;
		if (in.couponCode() != null) {
			coupon = discounts.findByStoreIdAndCode(storeId, in.couponCode()).orElseThrow(() -> new ApiException(
					HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.COUPON_NOT_FOUND, "This code does not exist"));
			String reason = pricing.ineligibleReason(coupon, subtotal, now);
			if (reason != null) {
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, reason, couponMessage(reason));
			}
		}
		PricingService.Totals totals = pricing.compute(subtotal, lines.size(), coupon,
				PricingService.Rates.of(settings.getShippingFlatRate(), settings.getFreeShippingOver(),
						settings.getTaxRate()), in.pickup(), now);
		if (request.getExpectedTotal() != null
				&& request.getExpectedTotal().subtract(totals.total()).abs().compareTo(new BigDecimal("0.01")) > 0) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.PRICE_CHANGED,
					"The total changed since the cart was priced",
					Map.of("expectedTotal", request.getExpectedTotal(), "total", totals.total()));
		}
		// 3. stock, atomically per product; undo what was taken if one product runs out
		Map<String, Integer> taken = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> entry : wanted.entrySet()) {
			boolean ok = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(entry.getKey()))
					.and("storeId").is(storeId).and("status").is("active").and("deletedAt").is(null)
					.and("stock").gte(entry.getValue())), new Update().inc("stock", -entry.getValue())
					.set("updatedAt", now), ProductDocument.class).getModifiedCount() == 1;
			if (!ok) {
				restock(storeId, taken);
				int available = products.findByStoreIdAndIdAndDeletedAtIsNull(storeId, entry.getKey())
						.map(ProductDocument::getStock).orElse(0);
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.OUT_OF_STOCK,
						"Not enough stock for \"" + found.get(entry.getKey()).getTitle() + "\"",
						Map.of("productId", entry.getKey(), "available", available));
			}
			taken.put(entry.getKey(), entry.getValue());
		}
		boolean couponTaken = false;
		try {
			// 4. coupon usage, atomic against the limit
			if (coupon != null) {
				couponTaken = mongo.updateFirst(Query.query(new Criteria().andOperator(
						Criteria.where("_id").is(new ObjectId(coupon.getId())).and("active").is(true),
						new Criteria().orOperator(Criteria.where("usageLimit").is(0),
								Criteria.expr(ComparisonOperators.valueOf("used").lessThan("usageLimit"))))),
						new Update().inc("used", 1), DiscountDocument.class).getModifiedCount() == 1;
				if (!couponTaken) {
					throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.COUPON_LIMIT_REACHED,
							couponMessage(ErrorCode.COUPON_LIMIT_REACHED));
				}
			}
			// 5. customer, number, order
			CustomerDocument customer = upsertCustomer(storeId, in, request, now);
			long seq = nextSeq(storeId);
			boolean card = "Card".equalsIgnoreCase(in.payment());
			String firstNote = admin ? "Order created by staff" : "Order received from the storefront";
			OrderDocument order = OrderDocument.builder().storeId(storeId).number("#" + seq).seq(seq)
					.customerId(customer.getId()).customerName(in.name()).email(in.email()).phone(in.phone())
					.lines(lines).status(OrderDocument.PENDING).paymentMethod(in.payment())
					.paymentStatus(card ? "paid" : "pending")
					.shippingAddress(new OrderDocument.ShippingAddress(in.address(), in.city(), in.country(),
							in.postalCode()))
					.delivery(in.delivery()).subtotal(totals.subtotal()).discount(totals.discount())
					.shipping(totals.shipping()).tax(totals.tax()).total(totals.total())
					.coupon(coupon == null ? null : coupon.getCode()).currency(currency(store))
					.timeline(new ArrayList<>(List.of(new OrderDocument.TimelineEntry(OrderDocument.PENDING, now,
							firstNote, actorId))))
					.internalNote("").customerNote(in.notes()).idempotencyKey(idempotencyKey)
					.source(admin ? "admin" : "storefront").placedAt(now).createdAt(now).updatedAt(now).build();
			if (card) {
				order.getTimeline().add(new OrderDocument.TimelineEntry(OrderDocument.PENDING, now,
						"Card payment simulated as paid", null));
			}
			OrderDocument saved = orders.save(order);
			afterPlaced(store, saved, taken, now);
			return saved;
		} catch (RuntimeException ex) {
			restock(storeId, taken);
			if (couponTaken) {
				mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(coupon.getId()))
						.and("used").gt(0)), new Update().inc("used", -1), DiscountDocument.class);
			}
			throw ex;
		}
	}

	/** The webhook payload of an order: ids and money only, never the customer's name, e-mail or address. */
	private static java.util.Map<String, Object> orderEvent(OrderDocument order) {
		java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
		m.put("orderId", order.getId());
		m.put("number", order.getNumber());
		m.put("status", order.getStatus());
		m.put("paymentStatus", order.getPaymentStatus());
		m.put("total", order.getTotal());
		m.put("currency", order.getCurrency());
		return m;
	}

	private void afterPlaced(StoreDocument store, OrderDocument order, Map<String, Integer> taken, Instant now) {
		String storeId = store.getId();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getCustomerId()))),
				new Update().inc("ordersCount", 1).inc("totalSpent", order.getTotal()).set("lastOrderAt", now),
				CustomerDocument.class);
		for (Map.Entry<String, Integer> entry : taken.entrySet()) {
			int after = products.findByStoreIdAndIdAndDeletedAtIsNull(storeId, entry.getKey())
					.map(ProductDocument::getStock).orElse(0);
			mongo.insert(StockMovementDocument.builder().storeId(storeId).productId(entry.getKey())
					.before(after + entry.getValue()).after(after).delta(-entry.getValue())
					.reason("Order " + order.getNumber()).actorId(null).at(now).build());
		}
		try {
			notifications.create(storeId, "order.new", "New order " + order.getNumber(),
					order.getCustomerName() + " ordered " + order.getTotal().toPlainString() + " "
							+ order.getCurrency(), "/orders/" + order.getId());
			sendMail(store, order, "Order " + order.getNumber() + " received");
		} catch (RuntimeException ex) {
			log.warn("Order {} saved but a side effect failed: {}", order.getNumber(), ex.toString());
		}
		emit(storeId, "order.created", orderEvent(order));
	}

	private CustomerDocument upsertCustomer(String storeId, Cleaned in, PlaceOrderRequest r, Instant now) {
		String address = in.address().isEmpty() ? null : (in.address() + (in.city().isEmpty() ? "" : ", " + in.city()));
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				Update update = new Update().setOnInsert("name", in.name()).setOnInsert("phone", in.phone())
						.setOnInsert("address", address).setOnInsert("createdAt", now)
						.setOnInsert("ordersCount", 0).setOnInsert("totalSpent", BigDecimal.ZERO)
						.setOnInsert("tags", new ArrayList<String>()).set("updatedAt", now);
				if (Boolean.TRUE.equals(r.getMarketingOptIn())) {
					update.set("marketingOptIn", true);
				} else {
					update.setOnInsert("marketingOptIn", false);
				}
				return mongo.findAndModify(Query.query(Criteria.where("storeId").is(storeId).and("email")
						.is(in.email())), update, FindAndModifyOptions.options().upsert(true).returnNew(true),
						CustomerDocument.class);
			} catch (DuplicateKeyException ex) {
				// a parallel order of the same shopper created it first: the second pass finds it
			}
		}
		return customers.findByStoreIdAndEmail(storeId, in.email()).orElseThrow();
	}

	private long nextSeq(String storeId) {
		Document counter = mongo.findAndModify(Query.query(Criteria.where("_id").is("orders:" + storeId)),
				new Update().inc("seq", 1), FindAndModifyOptions.options().upsert(true).returnNew(true),
				Document.class, "counters");
		long n = ((Number) counter.get("seq")).longValue();
		return FIRST_NUMBER - 1 + n;
	}

	private void restock(String storeId, Map<String, Integer> quantities) {
		for (Map.Entry<String, Integer> entry : quantities.entrySet()) {
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(entry.getKey()))
					.and("storeId").is(storeId)), new Update().inc("stock", entry.getValue()), ProductDocument.class);
		}
	}

	private Map<String, String> normaliseSelections(ProductDocument product, Map<String, String> sent) {
		Map<String, String> chosen = sent == null ? Map.of() : sent;
		Issues issues = new Issues();
		Map<String, String> full = new LinkedHashMap<>();
		for (ProductDocument.Variant variant : product.getVariants()) {
			String value = chosen.get(variant.getId());
			if (value == null || value.isBlank()) {
				value = variant.getOptions().isEmpty() ? "" : variant.getOptions().get(0);
			} else if (!variant.getOptions().contains(value)) {
				issues.add("selections." + variant.getId(), "\"" + value + "\" is not an option of "
						+ product.getTitle());
			}
			full.put(variant.getId(), value);
		}
		for (String key : chosen.keySet()) {
			if (product.getVariants().stream().noneMatch(v -> v.getId().equals(key))) {
				issues.add("selections." + key, "unknown option group");
			}
		}
		issues.throwIfAny();
		return full;
	}

	private static String firstImage(ProductDocument product) {
		return product.getImages().stream().map(ProductDocument.Image::getUrl).filter(u -> u != null).findFirst()
				.orElse(null);
	}

	private static String currency(StoreDocument store) {
		return store.getIdentity() == null ? null : store.getIdentity().getCurrency();
	}

	static String couponMessage(String code) {
		return switch (code) {
			case ErrorCode.COUPON_NOT_FOUND -> "This code does not exist";
			case ErrorCode.COUPON_INACTIVE -> "This code is not active";
			case ErrorCode.COUPON_EXPIRED -> "This code has expired";
			case ErrorCode.COUPON_MIN_NOT_MET -> "The cart is below the minimum for this code";
			case ErrorCode.COUPON_LIMIT_REACHED -> "This code has been used the maximum number of times";
			default -> "This code cannot be used";
		};
	}

	// ------------------------------------------------------------------ guest side (T-31, T-33)

	public OrderDocument lookup(String storeId, String number, String email) {
		OrderDocument order = orders.findByStoreIdAndNumber(storeId, normaliseNumber(number)).orElse(null);
		if (order == null || email == null || !order.getEmail().equalsIgnoreCase(email.trim())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found");
		}
		return order;
	}

	/** T-33: the shopper cancels while the order is still pending. */
	public OrderDocument cancelAsCustomer(StoreDocument store, String number, String email) {
		OrderDocument order = lookup(store.getId(), number, email);
		if (!OrderDocument.PENDING.equals(order.getStatus())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.INVALID_TRANSITION,
					"Only a pending order can be cancelled by the customer");
		}
		return transition(store, order, OrderDocument.CANCELLED, "Cancelled by the customer", null);
	}

	/** T-35 (demo only). */
	public OrderDocument simulatePayment(String storeId, String orderId, String outcome) {
		OrderDocument order = find(storeId, orderId);
		if (!Set.of("paid", "failed").contains(outcome)) {
			throw new Issues().add("outcome", "must be paid or failed").asException();
		}
		String status = "paid".equals(outcome) ? "paid" : "pending";
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))),
				new Update().set("paymentStatus", status).push("timeline",
						new OrderDocument.TimelineEntry(order.getStatus(), Instant.now(),
								"Simulated payment: " + outcome, null)), OrderDocument.class);
		return find(storeId, orderId);
	}

	static String normaliseNumber(String number) {
		String n = number == null ? "" : number.trim();
		return n.startsWith("#") ? n : "#" + n;
	}

	// ------------------------------------------------------------------ L-01 / L-02 read

	public OrderPage list(String storeId, OrderFilter filter, Pageable pageable) {
		Query query = new Query(criteria(storeId, filter, true));
		long total = mongo.count(query, OrderDocument.class);
		Sort sort = pageable.getSort().isSorted() ? mapSort(pageable.getSort())
				: Sort.by(Sort.Direction.DESC, "placedAt");
		List<OrderView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), sort.and(Sort.by(Sort.Direction.DESC, "id")))), OrderDocument.class)
				.stream().map(o -> view(o, null)).toList();
		Page<OrderView> page = PageableExecutionUtils.getPage(rows, pageable, () -> total);
		return new OrderPage(page.getContent(), page.getNumber() + 1, page.getSize(), page.getTotalElements(),
				page.getTotalPages(), facets(storeId, filter));
	}

	private static Sort mapSort(Sort sort) {
		List<Sort.Order> mapped = new ArrayList<>();
		for (Sort.Order order : sort) {
			String property = switch (order.getProperty()) {
				case "createdAt" -> "placedAt";
				case "number" -> "seq";
				default -> order.getProperty();
			};
			mapped.add(new Sort.Order(order.getDirection(), property));
		}
		return Sort.by(mapped);
	}

	/** Counts per status for the filter chips: every filter applies except the status one. */
	private Map<String, Long> facets(String storeId, OrderFilter filter) {
		Aggregation aggregation = Aggregation.newAggregation(Aggregation.match(criteria(storeId, filter, false)),
				Aggregation.group("status").count().as("n"));
		Map<String, Long> counts = new LinkedHashMap<>();
		STATUS_ORDER.forEach(s -> counts.put(s, 0L));
		for (Document d : mongo.aggregate(aggregation, "orders", Document.class).getMappedResults()) {
			counts.put(d.getString("_id"), ((Number) d.get("n")).longValue());
		}
		return counts;
	}

	private Criteria criteria(String storeId, OrderFilter f, boolean withStatus) {
		List<Criteria> all = new ArrayList<>();
		all.add(Criteria.where("storeId").is(storeId));
		if (withStatus && f.status() != null && !f.status().isBlank()) {
			all.add(Criteria.where("status").in((Object[]) f.status().split(",")));
		}
		if (f.paymentStatus() != null && !f.paymentStatus().isBlank()) {
			all.add(Criteria.where("paymentStatus").in((Object[]) f.paymentStatus().split(",")));
		}
		Instant from = parseInstant(f.from(), false, "from");
		Instant to = parseInstant(f.to(), true, "to");
		if (from != null) {
			all.add(Criteria.where("placedAt").gte(Date.from(from)));
		}
		if (to != null) {
			all.add(Criteria.where("placedAt").lte(Date.from(to)));
		}
		if (f.minTotal() != null) {
			all.add(Criteria.where("total").gte(f.minTotal()));
		}
		if (f.maxTotal() != null) {
			all.add(Criteria.where("total").lte(f.maxTotal()));
		}
		if (f.customerId() != null && !f.customerId().isBlank()) {
			all.add(Criteria.where("customerId").is(f.customerId()));
		}
		if (f.ids() != null && !f.ids().isBlank()) {
			all.add(Criteria.where("_id").in(Arrays.stream(f.ids().split(",")).map(String::trim)
					.filter(ObjectId::isValid).map(ObjectId::new).toList()));
		}
		if (f.q() != null && !f.q().isBlank()) {
			Pattern pattern = Pattern.compile(Pattern.quote(f.q().trim().replaceFirst("^#", "")),
					Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("number").regex(pattern),
					Criteria.where("customerName").regex(pattern), Criteria.where("email").regex(pattern)));
		}
		return new Criteria().andOperator(all);
	}

	private static Instant parseInstant(String value, boolean endOfDay, String field) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			if (value.length() <= 10) {
				LocalDate day = LocalDate.parse(value);
				return endOfDay ? day.plusDays(1).atStartOfDay().minusNanos(1_000_000).toInstant(ZoneOffset.UTC)
						: day.atStartOfDay().toInstant(ZoneOffset.UTC);
			}
			return Instant.parse(value);
		} catch (DateTimeParseException ex) {
			throw new Issues().add(field, "must be an ISO date or date-time").asException();
		}
	}

	/** Finds by id or by display number ({@code 1081}, {@code #1081}). */
	public OrderDocument find(String storeId, String idOrNumber) {
		if (idOrNumber != null && ObjectId.isValid(idOrNumber)) {
			Optional<OrderDocument> byId = orders.findByStoreIdAndId(storeId, idOrNumber);
			if (byId.isPresent()) {
				return byId.get();
			}
		}
		return orders.findByStoreIdAndNumber(storeId, normaliseNumber(idOrNumber))
				.orElseThrow(OrderService::notFound);
	}

	/** L-02: opening an order marks it as seen. */
	public OrderView detail(String storeId, String idOrNumber) {
		OrderDocument order = find(storeId, idOrNumber);
		if (order.getSeenAt() == null) {
			order.setSeenAt(Instant.now());
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))
					.and("seenAt").is(null)), new Update().set("seenAt", order.getSeenAt()), OrderDocument.class);
		}
		CustomerSummary customer = customers.findById(order.getCustomerId())
				.map(c -> new CustomerSummary(c.getId(), c.getName(), c.getEmail(), c.getPhone(), c.getOrdersCount(),
						c.getTotalSpent()))
				.orElse(null);
		return view(order, customer);
	}

	public OrderStats stats(String storeId) {
		Map<String, Long> byStatus = facets(storeId, new OrderFilter(null, null, null, null, null, null, null, null,
				null));
		long unread = mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("seenAt").is(null)),
				OrderDocument.class);
		return new OrderStats(byStatus, byStatus.getOrDefault("pending", 0L), unread);
	}

	// ------------------------------------------------------------------ L-04 … L-08 writes

	public OrderView changeStatus(StoreDocument store, String userId, String idOrNumber, StatusRequest request,
			String ip, String agent) {
		OrderDocument order = find(store.getId(), idOrNumber);
		String to = request.getStatus() == null ? "" : request.getStatus().trim().toLowerCase(Locale.ROOT);
		if (!TRANSITIONS.containsKey(to)) {
			throw new Issues().add("status", "must be one of " + STATUS_ORDER).asException();
		}
		String note = request.getNote() == null ? "" : request.getNote().trim();
		if (note.length() > 500) {
			throw new Issues().add("note", "at most 500 characters").asException();
		}
		OrderDocument updated = transition(store, order, to, note.isEmpty() ? "Status changed to " + to : note,
				userId);
		audit.logStore(userId, store.getId(), order.getId(), AuditAction.ORDER_STATUS_CHANGED, ip, agent);
		return view(updated, null);
	}

	/**
	 * Moves an order to {@code to} only if it is still in a state that allows it. The conditional update makes two
	 * parallel cancels restock once.
	 */
	private OrderDocument transition(StoreDocument store, OrderDocument order, String to, String note,
			String actorId) {
		String from = order.getStatus();
		if (!TRANSITIONS.getOrDefault(from, Set.of()).contains(to)) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.INVALID_TRANSITION,
					"An order cannot go from " + from + " to " + to);
		}
		Instant now = Instant.now();
		Update update = new Update().set("status", to).set("updatedAt", now).push("timeline",
				new OrderDocument.TimelineEntry(to, now, note, actorId));
		if (OrderDocument.DELIVERED.equals(to) && "pending".equals(order.getPaymentStatus())) {
			update.set("paymentStatus", "paid");
		}
		boolean won = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))
				.and("storeId").is(store.getId()).and("status").is(from)), update, OrderDocument.class)
				.getModifiedCount() == 1;
		if (!won) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.INVALID_TRANSITION,
					"The order changed in the meantime; reload it");
		}
		if (OrderDocument.CANCELLED.equals(to)) {
			onCancelled(store.getId(), order, now);
		}
		OrderDocument fresh = find(store.getId(), order.getId());
		java.util.Map<String, Object> changed = orderEvent(fresh);
		changed.put("from", from);
		emit(store.getId(), "order.status_changed", changed);
		try {
			sendMail(store, fresh, "Order " + fresh.getNumber() + " is now " + to);
		} catch (RuntimeException ex) {
			log.warn("Status mail for {} failed: {}", fresh.getNumber(), ex.toString());
		}
		return fresh;
	}

	/** Stock back on the shelf (once), the customer's totals and the coupon usage undone. */
	private void onCancelled(String storeId, OrderDocument order, Instant now) {
		restockOrder(storeId, order, "Order " + order.getNumber() + " cancelled", now);
		BigDecimal refunded = order.getRefundedAmount() == null ? BigDecimal.ZERO : order.getRefundedAmount();
		BigDecimal spent = order.getTotal().subtract(refunded).max(BigDecimal.ZERO);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getCustomerId()))
				.and("ordersCount").gt(0)), new Update().inc("ordersCount", -1).inc("totalSpent", spent.negate()),
				CustomerDocument.class);
		if (order.getCoupon() != null) {
			mongo.updateFirst(Query.query(Criteria.where("storeId").is(storeId).and("code").is(order.getCoupon())
					.and("used").gt(0)), new Update().inc("used", -1), DiscountDocument.class);
		}
	}

	/** Puts the lines back once; {@code restocked} makes a second call a no-op. */
	private void restockOrder(String storeId, OrderDocument order, String reason, Instant now) {
		boolean first = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))
				.and("restocked").ne(true)), new Update().set("restocked", true), OrderDocument.class)
				.getModifiedCount() == 1;
		if (!first) {
			return;
		}
		Map<String, Integer> quantities = new LinkedHashMap<>();
		order.getLines().forEach(l -> quantities.merge(l.getProductId(), l.getQuantity(), Integer::sum));
		restock(storeId, quantities);
		for (Map.Entry<String, Integer> entry : quantities.entrySet()) {
			int after = products.findByStoreIdAndIdAndDeletedAtIsNull(storeId, entry.getKey())
					.map(ProductDocument::getStock).orElse(entry.getValue());
			mongo.insert(StockMovementDocument.builder().storeId(storeId).productId(entry.getKey())
					.before(after - entry.getValue()).after(after).delta(entry.getValue()).reason(reason).at(now)
					.build());
		}
	}

	public OrderView patch(String storeId, String userId, String idOrNumber, OrderPatchRequest request, String ip,
			String agent) {
		OrderDocument order = find(storeId, idOrNumber);
		Issues issues = new Issues();
		Update update = new Update().set("updatedAt", Instant.now());
		if (request.getTrackingNumber() != null) {
			String value = request.getTrackingNumber().trim();
			if (value.length() > 80) {
				issues.add("trackingNumber", "at most 80 characters");
			}
			update.set("trackingNumber", value.isEmpty() ? null : value);
		}
		if (request.getCarrier() != null) {
			String value = request.getCarrier().trim();
			if (value.length() > 60) {
				issues.add("carrier", "at most 60 characters");
			}
			update.set("carrier", value.isEmpty() ? null : value);
		}
		if (request.getInternalNote() != null) {
			if (request.getInternalNote().length() > 2000) {
				issues.add("internalNote", "at most 2000 characters");
			}
			update.set("internalNote", request.getInternalNote().trim());
		}
		if (request.getPaymentStatus() != null) {
			if (!PAYMENT_STATUSES.contains(request.getPaymentStatus())
					|| "refunded".equals(request.getPaymentStatus())) {
				issues.add("paymentStatus", "must be pending or paid (use the refund action to refund)");
			} else if ("refunded".equals(order.getPaymentStatus())) {
				issues.add("paymentStatus", "a refunded order cannot change payment status");
			}
			update.set("paymentStatus", request.getPaymentStatus());
		}
		issues.throwIfAny();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))), update,
				OrderDocument.class);
		audit.logStore(userId, storeId, order.getId(), AuditAction.ORDER_UPDATED, ip, agent);
		return view(find(storeId, order.getId()), null);
	}

	public OrderView addNote(String storeId, String userId, String idOrNumber, NoteRequest request) {
		OrderDocument order = find(storeId, idOrNumber);
		String note = request.getNote() == null ? "" : request.getNote().trim();
		if (note.isEmpty() || note.length() > 1000) {
			throw new Issues().add("note", "1 to 1000 characters").asException();
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))), new Update()
				.push("timeline", new OrderDocument.TimelineEntry(order.getStatus(), Instant.now(), "Note: " + note,
						userId)).set("updatedAt", Instant.now()), OrderDocument.class);
		return view(find(storeId, order.getId()), null);
	}

	/** L-07: simulated gateway, so a paid order flips to refunded and the money is "returned" at once. */
	public OrderView refund(StoreDocument store, String userId, String idOrNumber, RefundRequest request, String ip,
			String agent) {
		OrderDocument order = find(store.getId(), idOrNumber);
		Issues issues = new Issues();
		String reason = request.getReason() == null ? "" : request.getReason().trim();
		if (reason.isEmpty() || reason.length() > 300) {
			issues.add("reason", "1 to 300 characters");
		}
		BigDecimal amount = request.getAmount() == null ? order.getTotal()
				: request.getAmount().setScale(2, RoundingMode.HALF_UP);
		if (amount.signum() <= 0 || amount.compareTo(order.getTotal()) > 0) {
			issues.add("amount", "must be greater than 0 and at most the order total");
		}
		issues.throwIfAny();
		if (!"paid".equals(order.getPaymentStatus())) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
					"Only a paid order can be refunded");
		}
		Instant now = Instant.now();
		boolean won = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))
				.and("paymentStatus").is("paid")), new Update().set("paymentStatus", "refunded")
				.set("refundedAmount", amount).set("updatedAt", now).push("timeline",
						new OrderDocument.TimelineEntry(order.getStatus(), now,
								"Refunded " + amount.toPlainString() + " " + order.getCurrency() + ": " + reason,
								userId)), OrderDocument.class).getModifiedCount() == 1;
		if (!won) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
					"The payment status changed in the meantime");
		}
		if (!OrderDocument.CANCELLED.equals(order.getStatus())) {
			// a cancelled order already left the customer's totals when it was cancelled
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getCustomerId()))),
					new Update().inc("totalSpent", amount.negate()), CustomerDocument.class);
		}
		if (Boolean.TRUE.equals(request.getRestock())) {
			restockOrder(store.getId(), order, "Order " + order.getNumber() + " refunded", now);
		}
		audit.logStore(userId, store.getId(), order.getId(), AuditAction.ORDER_REFUNDED, ip, agent);
		java.util.Map<String, Object> refunded = orderEvent(order);
		refunded.put("refundedAmount", amount);
		emit(store.getId(), "order.refunded", refunded);
		return view(find(store.getId(), order.getId()), null);
	}

	public void resendConfirmation(StoreDocument store, String idOrNumber) {
		OrderDocument order = find(store.getId(), idOrNumber);
		sendMail(store, order, "Order " + order.getNumber() + " confirmation");
	}

	public void delete(String storeId, String userId, String idOrNumber, String ip, String agent) {
		OrderDocument order = find(storeId, idOrNumber);
		if (!OrderDocument.CANCELLED.equals(order.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
					"Only a cancelled order can be deleted");
		}
		orders.delete(order);
		audit.logStore(userId, storeId, order.getId(), AuditAction.ORDER_DELETED, ip, agent);
	}

	// ------------------------------------------------------------------ L-09 bulk, L-10 CSV

	public BulkResult bulk(StoreDocument store, String userId, BulkRequest request, String ip, String agent) {
		Issues issues = new Issues();
		List<String> ids = request.getIds() == null ? List.of() : request.getIds().stream().distinct().toList();
		if (ids.isEmpty() || ids.size() > MAX_BULK) {
			issues.add("ids", "send between 1 and " + MAX_BULK + " ids");
		}
		String action = request.getAction() == null ? "" : request.getAction();
		if (!Set.of("confirm", "ship", "deliver", "cancel", "delete", "export").contains(action)) {
			issues.add("action", "must be confirm, ship, deliver, cancel, delete or export");
		}
		issues.throwIfAny();
		List<String> done = new ArrayList<>();
		List<BulkFailure> failed = new ArrayList<>();
		for (String id : ids) {
			try {
				switch (action) {
					case "confirm" -> changeStatus(store, userId, id, status(OrderDocument.CONFIRMED), ip, agent);
					case "ship" -> changeStatus(store, userId, id, status(OrderDocument.SHIPPED), ip, agent);
					case "deliver" -> changeStatus(store, userId, id, status(OrderDocument.DELIVERED), ip, agent);
					case "cancel" -> changeStatus(store, userId, id, status(OrderDocument.CANCELLED), ip, agent);
					case "delete" -> delete(store.getId(), userId, id, ip, agent);
					default -> find(store.getId(), id);
				}
				done.add(id);
			} catch (ApiException ex) {
				failed.add(new BulkFailure(id, ex.getCode()));
			}
		}
		return new BulkResult(action, done, failed);
	}

	private static StatusRequest status(String value) {
		StatusRequest request = new StatusRequest();
		request.setStatus(value);
		return request;
	}

	public byte[] exportCsv(String storeId, OrderFilter filter) {
		List<OrderDocument> rows = mongo.find(Query.of(new Query(criteria(storeId, filter, true)))
				.with(Sort.by(Sort.Direction.DESC, "placedAt")).limit(10_000), OrderDocument.class);
		StringBuilder csv = new StringBuilder("﻿");
		csv.append("Number,Date,Customer,Email,Phone,Status,Payment,Payment status,Delivery,Items,Subtotal,")
				.append("Discount,Shipping,Tax,Total,Currency,Coupon,Tracking\r\n");
		for (OrderDocument o : rows) {
			int items = o.getLines().stream().mapToInt(OrderDocument.Line::getQuantity).sum();
			csv.append(String.join(",", cell(o.getNumber()), cell(String.valueOf(o.getPlacedAt())),
					cell(o.getCustomerName()), cell(o.getEmail()), cell(o.getPhone()), cell(o.getStatus()),
					cell(o.getPaymentMethod()), cell(o.getPaymentStatus()), cell(o.getDelivery()),
					String.valueOf(items), o.getSubtotal().toPlainString(), o.getDiscount().toPlainString(),
					o.getShipping().toPlainString(), o.getTax().toPlainString(), o.getTotal().toPlainString(),
					cell(o.getCurrency()), cell(o.getCoupon()), cell(o.getTrackingNumber()))).append("\r\n");
		}
		return csv.toString().getBytes(StandardCharsets.UTF_8);
	}

	/** Quotes a text cell and defuses spreadsheet formulas ({@code = + - @}). */
	static String cell(String value) {
		if (value == null) {
			return "";
		}
		String safe = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
		return "\"" + safe.replace("\"", "\"\"") + "\"";
	}

	// ------------------------------------------------------------------ mapping, mail

	private void sendMail(StoreDocument store, OrderDocument order, String subject) {
		String storeName = store.getIdentity() == null ? "the store" : store.getIdentity().getName();
		StringBuilder body = new StringBuilder("Hello ").append(order.getCustomerName()).append(",\n\n")
				.append(subject).append(" at ").append(storeName).append(".\n");
		order.getLines().forEach(l -> body.append("- ").append(l.getQuantity()).append(" x ").append(l.getTitle())
				.append("\n"));
		body.append("Total: ").append(order.getTotal().toPlainString()).append(' ').append(order.getCurrency())
				.append("\nTrack it: ").append(trackingUrl(store, order)).append('\n');
		mail.sendOrderMail(order.getEmail(), subject, body.toString());
	}

	public String trackingUrl(StoreDocument store, OrderDocument order) {
		return links.page(store, "order/" + order.getNumber().substring(1) + "?token="
				+ lookupToken(store.getId(), order));
	}

	private static final String LINK_LABEL = "order-link";

	/** T-32: a signed, 30-day link token for one order (it is e-mailed with the confirmation). */
	public String lookupToken(String storeId, OrderDocument order) {
		return secrets.sign(LINK_LABEL, storeId + ":" + order.getId() + ":"
				+ Instant.now().plus(Duration.ofDays(30)).getEpochSecond());
	}

	/** T-32: the order a valid, unexpired token of {@code storeId} points at; 404 otherwise. */
	public OrderDocument lookupByToken(String storeId, String token) {
		String payload = token == null ? null : secrets.verify(LINK_LABEL, token);
		String[] parts = payload == null ? new String[0] : payload.split(":");
		try {
			if (parts.length == 3 && parts[0].equals(storeId) && Long.parseLong(parts[2]) >= Instant.now()
					.getEpochSecond()) {
				return orders.findByStoreIdAndId(storeId, parts[1]).orElseThrow(OrderService::tokenInvalid);
			}
		} catch (NumberFormatException ex) {
			// falls through to the 404 below
		}
		throw tokenInvalid();
	}

	private static ApiException tokenInvalid() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found");
	}

	public PlacedOrder placedView(StoreDocument store, OrderDocument o) {
		boolean paid = "paid".equals(o.getPaymentStatus());
		return new PlacedOrder(o.getId(), o.getNumber(), o.getStatus(), o.getTotal(), o.getCurrency(),
				trackingUrl(store, o), new PaymentView(o.getPaymentMethod(), o.getPaymentStatus(),
						paid ? null : "Pay on delivery"));
	}

	public OrderView view(OrderDocument o, CustomerSummary customer) {
		return new OrderView(o.getId(), o.getNumber(), o.getStatus(), o.getPaymentMethod(), o.getPaymentStatus(),
				o.getDelivery(), o.getCustomerId(), o.getCustomerName(), o.getEmail(), o.getPhone(), lines(o),
				address(o), o.getSubtotal(), o.getDiscount(), o.getShipping(), o.getTax(), o.getTotal(),
				o.getRefundedAmount(), o.getCoupon(), o.getCurrency(), timeline(o, true), o.getInternalNote(),
				o.getCustomerNote(), o.getTrackingNumber(), o.getCarrier(), o.getSource(), o.getSeenAt() == null,
				o.getPlacedAt(), o.getUpdatedAt(), customer);
	}

	public PublicOrderView publicView(OrderDocument o) {
		return new PublicOrderView(o.getId(), o.getNumber(), o.getStatus(), o.getPaymentMethod(),
				o.getPaymentStatus(), o.getDelivery(), o.getCustomerName(), o.getEmail(), lines(o), address(o),
				o.getSubtotal(), o.getDiscount(), o.getShipping(), o.getTax(), o.getTotal(), o.getCoupon(),
				o.getCurrency(), timeline(o, false), o.getTrackingNumber(), o.getCarrier(), o.getPlacedAt(),
				OrderDocument.PENDING.equals(o.getStatus()));
	}

	private List<LineView> lines(OrderDocument o) {
		return o.getLines().stream().map(l -> new LineView(l.getProductId(), l.getTitle(), l.getPrice(),
				l.getQuantity(), l.getSelections(), l.getSku(),
				l.getImage() == null ? null : media.absolute(l.getImage()))).toList();
	}

	private static AddressView address(OrderDocument o) {
		OrderDocument.ShippingAddress a = o.getShippingAddress();
		return a == null ? null : new AddressView(a.getAddress(), a.getCity(), a.getCountry(), a.getPostalCode());
	}

	/** Guests see the steps but never staff notes. */
	private static List<TimelineView> timeline(OrderDocument o, boolean staff) {
		return o.getTimeline().stream()
				.filter(t -> staff || t.getNote() == null || !t.getNote().startsWith("Note: "))
				.map(t -> new TimelineView(t.getStatus(), t.getAt(), t.getNote())).toList();
	}

	private static String trim(String value) {
		return value == null ? "" : value.trim();
	}

	private String hash(PlaceOrderRequest request) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(request));
			return Base64.getEncoder().encodeToString(digest);
		} catch (JsonProcessingException | NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found");
	}
}
