package com.attia.advanced_auth_api.search;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/** S-05: the Ctrl+K palette. Case-insensitive substring match; the typed text is always escaped, never a regex. */
@Service
public class SearchService {
	public static final Set<String> TYPES = Set.of("orders", "products", "customers", "pages", "actions");
	private static final int MAX_QUERY = 60;
	private static final List<Action> ACTIONS = List.of(
			new Action("Go to Overview", "/", "overview dashboard home"),
			new Action("Go to Orders", "/orders", "orders sales"),
			new Action("Go to Products", "/products", "products catalogue inventory stock"),
			new Action("Add a product", "/products?new=1", "new product create add"),
			new Action("Go to Categories", "/categories", "categories collections"),
			new Action("Go to Customers", "/customers", "customers clients"),
			new Action("Go to Discounts", "/discounts", "discounts coupons promo codes"),
			new Action("Go to Appearance", "/appearance", "appearance design theme publish colours fonts"),
			new Action("Go to Settings", "/settings", "settings tax shipping payments pages team security"));

	private final MongoTemplate mongo;

	public SearchService(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	public record OrderHit(String id, String number, String customerName, BigDecimal total, String status) {
	}

	public record ProductHit(String id, String title, String sku, BigDecimal price, String image) {
	}

	public record CustomerHit(String id, String name, String email) {
	}

	public record PageHit(String id, String title) {
	}

	public record Action(String label, String path, String keywords) {
	}

	public record Results(List<OrderHit> orders, List<ProductHit> products, List<CustomerHit> customers,
			List<PageHit> pages, List<Action> actions) {
	}

	public Results search(StoreDocument store, String q, Set<String> types, int limit) {
		String text = q == null ? "" : q.trim();
		if (text.length() > MAX_QUERY) {
			text = text.substring(0, MAX_QUERY);
		}
		int cap = Math.max(1, Math.min(limit, 10));
		boolean all = types == null || types.isEmpty();
		String storeId = store.getId();
		Pattern pattern = Pattern.compile(Pattern.quote(text), Pattern.CASE_INSENSITIVE);
		boolean empty = text.isEmpty();
		List<OrderHit> orders = List.of();
		List<ProductHit> products = List.of();
		List<CustomerHit> customers = List.of();
		if (all || types.contains("orders")) {
			orders = empty ? List.of() : mongo.find(Query.query(Criteria.where("storeId").is(storeId).orOperator(
					Criteria.where("number").regex(pattern), Criteria.where("customerName").regex(pattern),
					Criteria.where("email").regex(pattern))).with(Sort.by(Sort.Direction.DESC, "placedAt"))
					.limit(cap), OrderDocument.class).stream().map(o -> new OrderHit(o.getId(), o.getNumber(),
							o.getCustomerName(), o.getTotal(), o.getStatus())).toList();
		}
		if (all || types.contains("products")) {
			products = empty ? List.of() : mongo.find(Query.query(Criteria.where("storeId").is(storeId)
					.and("deletedAt").is(null).orOperator(Criteria.where("title").regex(pattern),
							Criteria.where("sku").regex(pattern))).limit(cap), ProductDocument.class).stream()
					.map(p -> new ProductHit(p.getId(), p.getTitle(), p.getSku(), p.getPrice(),
							p.getImages() == null || p.getImages().isEmpty() ? null : p.getImages().get(0).getUrl()))
					.toList();
		}
		if (all || types.contains("customers")) {
			customers = empty ? List.of() : mongo.find(Query.query(Criteria.where("storeId").is(storeId)
					.and("anonymisedAt").is(null).orOperator(Criteria.where("name").regex(pattern),
							Criteria.where("email").regex(pattern))).limit(cap), CustomerDocument.class).stream()
					.map(c -> new CustomerHit(c.getId(), c.getName(), c.getEmail())).toList();
		}
		List<PageHit> pages = List.of();
		if (all || types.contains("pages")) {
			List<PageHit> found = new ArrayList<>();
			for (String name : store.getSettings().getPages()) {
				String id = name.toLowerCase(Locale.ROOT);
				String title = pageTitle(store, id);
				if (!empty && (title.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT))
						|| id.contains(text.toLowerCase(Locale.ROOT)))) {
					found.add(new PageHit(id, title));
				}
			}
			pages = found.stream().limit(cap).toList();
		}
		List<Action> actions = List.of();
		if (all || types.contains("actions")) {
			String needle = text.toLowerCase(Locale.ROOT);
			actions = ACTIONS.stream().filter(a -> needle.isEmpty() || a.label().toLowerCase(Locale.ROOT)
					.contains(needle) || a.keywords().contains(needle)).limit(cap).toList();
		}
		return new Results(orders, products, customers, pages, actions);
	}

	private static String pageTitle(StoreDocument store, String id) {
		String custom = store.getSettings().getPageTitles() == null ? null : store.getSettings().getPageTitles()
				.get(id);
		if (custom != null && !custom.isBlank()) {
			return custom;
		}
		return com.attia.advanced_auth_api.settings.StaticPages.defaultTitle(id);
	}
}
