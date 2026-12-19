package com.attia.advanced_auth_api.shopper;

import com.attia.advanced_auth_api.customer.PiiEraser;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.shopper.ShopperDtos.AddressRequest;
import com.attia.advanced_auth_api.shopper.ShopperDtos.AddressView;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ExportView;
import com.attia.advanced_auth_api.shopper.ShopperDtos.OrderRow;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ProfilePatch;
import com.attia.advanced_auth_api.shopper.ShopperDtos.ShopperView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** U-05, U-06, U-09 … U-13: the signed-in shopper's profile, address book, orders, export and erase. */
@Service
public class ShopperAccountService {
	static final int MAX_ADDRESSES = 10;

	private final ShopperRepository shoppers;
	private final ShopperAuthService auth;
	private final PasswordEncoder encoder;
	private final MongoTemplate mongo;
	private final AuditService audit;

	public ShopperAccountService(ShopperRepository shoppers, ShopperAuthService auth, PasswordEncoder encoder,
			MongoTemplate mongo, AuditService audit) {
		this.shoppers = shoppers;
		this.auth = auth;
		this.encoder = encoder;
		this.mongo = mongo;
		this.audit = audit;
	}

	public static ShopperView view(ShopperDocument s) {
		return new ShopperView(s.getId(), s.getEmail(), s.getName(), s.getPhone(), s.isMarketingOptIn(),
				s.isEmailVerified(), s.getCreatedAt());
	}

	static AddressView view(ShopperDocument.Address a) {
		return new AddressView(a.getId(), a.getLabel(), a.getName(), a.getPhone(), a.getAddress(), a.getCity(),
				a.getPostalCode(), a.getCountry(), a.isDefaultAddress());
	}

	private ShopperDocument load(String storeId, String shopperId) {
		return shoppers.findByStoreIdAndId(storeId, shopperId).filter(s -> s.getAnonymisedAt() == null)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED,
						"This account no longer exists"));
	}

	// ------------------------------------------------------------------ U-05 / U-06

	public ShopperView me(String storeId, String shopperId) {
		return view(load(storeId, shopperId));
	}

	public ShopperView patch(String storeId, String shopperId, ProfilePatch in) {
		ShopperDocument s = load(storeId, shopperId);
		if (in.name() != null) {
			if (in.name().isBlank()) {
				throw new Issues().add("name", "must not be blank").asException();
			}
			s.setName(in.name().trim());
		}
		if (in.phone() != null) {
			s.setPhone(in.phone().isBlank() ? null : in.phone().trim());
		}
		if (in.marketingOptIn() != null) {
			s.setMarketingOptIn(in.marketingOptIn());
			if (s.getCustomerId() != null) {
				mongo.updateFirst(Query.query(Criteria.where("_id").is(new org.bson.types.ObjectId(s.getCustomerId()))
						.and("storeId").is(storeId)), new org.springframework.data.mongodb.core.query.Update()
								.set("marketingOptIn", in.marketingOptIn()), "customers");
			}
		}
		return view(shoppers.save(s));
	}

	// ------------------------------------------------------------------ U-11

	public List<AddressView> addresses(String storeId, String shopperId) {
		return load(storeId, shopperId).getAddresses().stream().map(ShopperAccountService::view).toList();
	}

	public AddressView addAddress(String storeId, String shopperId, AddressRequest in) {
		ShopperDocument s = load(storeId, shopperId);
		if (s.getAddresses().size() >= MAX_ADDRESSES) {
			throw new Issues().add("address", "at most " + MAX_ADDRESSES + " addresses").asException();
		}
		ShopperDocument.Address a = new ShopperDocument.Address();
		a.setId(UUID.randomUUID().toString().substring(0, 12));
		apply(a, in);
		boolean first = s.getAddresses().isEmpty();
		if (first || Boolean.TRUE.equals(in.makeDefault())) {
			s.getAddresses().forEach(x -> x.setDefaultAddress(false));
			a.setDefaultAddress(true);
		}
		s.getAddresses().add(a);
		shoppers.save(s);
		return view(a);
	}

	public AddressView updateAddress(String storeId, String shopperId, String addressId, AddressRequest in) {
		ShopperDocument s = load(storeId, shopperId);
		ShopperDocument.Address a = find(s, addressId);
		apply(a, in);
		if (Boolean.TRUE.equals(in.makeDefault())) {
			s.getAddresses().forEach(x -> x.setDefaultAddress(false));
			a.setDefaultAddress(true);
		}
		shoppers.save(s);
		return view(a);
	}

	public void deleteAddress(String storeId, String shopperId, String addressId) {
		ShopperDocument s = load(storeId, shopperId);
		ShopperDocument.Address a = find(s, addressId);
		s.getAddresses().remove(a);
		if (a.isDefaultAddress() && !s.getAddresses().isEmpty()) {
			s.getAddresses().get(0).setDefaultAddress(true);
		}
		shoppers.save(s);
	}

	public AddressView makeDefault(String storeId, String shopperId, String addressId) {
		ShopperDocument s = load(storeId, shopperId);
		ShopperDocument.Address a = find(s, addressId);
		s.getAddresses().forEach(x -> x.setDefaultAddress(false));
		a.setDefaultAddress(true);
		shoppers.save(s);
		return view(a);
	}

	private static ShopperDocument.Address find(ShopperDocument s, String id) {
		return s.getAddresses().stream().filter(a -> a.getId().equals(id)).findFirst()
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Address not found"));
	}

	private static void apply(ShopperDocument.Address a, AddressRequest in) {
		a.setLabel(in.label() == null || in.label().isBlank() ? null : in.label().trim());
		a.setName(in.name().trim());
		a.setPhone(in.phone() == null || in.phone().isBlank() ? null : in.phone().trim());
		a.setAddress(in.address().trim());
		a.setCity(in.city().trim());
		a.setPostalCode(in.postalCode() == null || in.postalCode().isBlank() ? null : in.postalCode().trim());
		a.setCountry(in.country() == null || in.country().isBlank() ? null : in.country().trim());
	}

	// ------------------------------------------------------------------ U-09 / U-10

	public Page<OrderRow> orders(String storeId, String shopperId, Pageable pageable) {
		ShopperDocument s = load(storeId, shopperId);
		if (s.getCustomerId() == null) {
			return Page.empty(pageable);
		}
		Query query = ownOrders(s);
		long total = mongo.count(query, OrderDocument.class);
		List<OrderRow> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "placedAt"))), OrderDocument.class).stream()
				.map(o -> new OrderRow(o.getNumber(), o.getStatus(), o.getPaymentStatus(), o.getTotal(),
						o.getCurrency(), o.getLines().stream().mapToInt(OrderDocument.Line::getQuantity).sum(),
						o.getPlacedAt())).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	/** The shopper's own order, or 404 (an order of another customer is never confirmed to exist). */
	public OrderDocument order(String storeId, String shopperId, String number) {
		ShopperDocument s = load(storeId, shopperId);
		String normalised = number.startsWith("#") ? number : "#" + number;
		OrderDocument order = s.getCustomerId() == null ? null : mongo.findOne(Query.query(criteriaOf(s)
				.and("number").is(normalised)), OrderDocument.class);
		if (order == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found");
		}
		return order;
	}

	private static Criteria criteriaOf(ShopperDocument s) {
		return Criteria.where("storeId").is(s.getStoreId()).and("customerId").is(s.getCustomerId());
	}

	private static Query ownOrders(ShopperDocument s) {
		return Query.query(criteriaOf(s));
	}

	// ------------------------------------------------------------------ U-12 / U-13

	/** U-12: asks for the password again, then anonymises the account, its customer row and its orders. */
	public void erase(String storeId, String shopperId, String password, String ip, String userAgent) {
		ShopperDocument s = load(storeId, shopperId);
		if (!encoder.matches(password, s.getPasswordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.BAD_CREDENTIALS, "The password is wrong");
		}
		String email = s.getEmail();
		PiiEraser.eraseTraces(mongo, storeId, s.getId(), email);
		if (s.getCustomerId() != null) {
			PiiEraser.eraseCustomer(mongo, storeId, s.getCustomerId());
		}
		s.setEmail(PiiEraser.erasedEmail(s.getId()));
		s.setName("Deleted shopper");
		s.setPhone(null);
		s.setAddresses(new ArrayList<>());
		s.setMarketingOptIn(false);
		s.setPasswordHash(encoder.encode(UUID.randomUUID().toString()));
		s.setLocked(true);
		s.setAnonymisedAt(Instant.now());
		shoppers.save(s);
		auth.revokeAll(s.getId(), null);
		audit.logEvent("SHOPPER", s.getId(), storeId, AuditAction.SHOPPER_ERASED, "shopper", s.getId(), null, ip,
				userAgent);
	}

	/** U-13: everything the store holds about the shopper, as one JSON document. */
	public ExportView export(String storeId, String shopperId, String ip, String userAgent) {
		ShopperDocument s = load(storeId, shopperId);
		List<Map<String, Object>> orders = new ArrayList<>();
		if (s.getCustomerId() != null) {
			mongo.find(ownOrders(s).with(Sort.by(Sort.Direction.DESC, "placedAt")), OrderDocument.class)
					.forEach(o -> {
						Map<String, Object> row = new LinkedHashMap<>();
						row.put("number", o.getNumber());
						row.put("status", o.getStatus());
						row.put("placedAt", o.getPlacedAt());
						row.put("total", o.getTotal());
						row.put("currency", o.getCurrency());
						row.put("paymentMethod", o.getPaymentMethod());
						row.put("delivery", o.getDelivery());
						row.put("shippingAddress", o.getShippingAddress());
						row.put("lines", o.getLines());
						orders.add(row);
					});
		}
		List<String> wishlist = new ArrayList<>();
		org.bson.Document list = mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("shopperId")
				.is(s.getId())), org.bson.Document.class, "wishlists");
		if (list != null && list.get("productIds") instanceof List<?> ids) {
			ids.forEach(id -> wishlist.add(String.valueOf(id)));
		}
		List<Map<String, Object>> reviews = new ArrayList<>();
		mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("shopperId").is(s.getId())),
				org.bson.Document.class, "reviews").forEach(d -> {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("productId", d.get("productId"));
					row.put("rating", d.get("rating"));
					row.put("title", d.get("title"));
					row.put("body", d.get("body"));
					row.put("status", d.get("status"));
					row.put("createdAt", d.get("createdAt"));
					reviews.add(row);
				});
		org.bson.Document news = mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("email")
				.is(s.getEmail())), org.bson.Document.class, "newsletter_subscribers");
		Map<String, Object> newsletter = new LinkedHashMap<>();
		newsletter.put("subscribed", news != null && "confirmed".equals(news.getString("status")));
		newsletter.put("status", news == null ? null : news.getString("status"));
		audit.logEvent("SHOPPER", s.getId(), storeId, AuditAction.SHOPPER_EXPORTED, "shopper", s.getId(), null, ip,
				userAgent);
		return new ExportView(Instant.now(), view(s), s.getAddresses().stream().map(ShopperAccountService::view)
				.toList(), orders, wishlist, reviews, newsletter);
	}
}
