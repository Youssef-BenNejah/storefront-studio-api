package com.attia.advanced_auth_api.settings;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.Data;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** R-01 … R-06. Every write is a field-level {@code $set}, so settings and identity edits never overwrite each other. */
@Service
public class SettingsService {
	private static final Set<String> CHECKOUT_STYLES = Set.of("one-page", "three-step");
	private static final Set<String> SOCIAL_KEYS = Set.of("instagram", "facebook", "tiktok", "whatsapp");
	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
	private static final int MAX_PAGE_CHARS = 20_000;

	private final MongoTemplate mongo;
	private final ReferenceData reference;
	private final HtmlSanitizer sanitizer;
	private final AuditService audit;

	public SettingsService(MongoTemplate mongo, ReferenceData reference, HtmlSanitizer sanitizer,
			AuditService audit) {
		this.mongo = mongo;
		this.reference = reference;
		this.sanitizer = sanitizer;
		this.audit = audit;
	}

	@Data
	public static class GeneralRequest {
		private String notificationEmail;
		private String footerText;
		private Map<String, String> socials;
	}

	@Data
	public static class CommerceRequest {
		private Double taxRate;
		private Double shippingFlatRate;
		private Double freeShippingOver;
		private Boolean pickupEnabled;
		private String checkoutStyle;
		private List<String> paymentMethods;
	}

	@Data
	public static class PageRequest {
		private String title;
		private String content;
		private Boolean visible;
	}

	@Data
	public static class PageOrderRequest {
		private List<String> pages;
	}

	public record Identity(String name, String slogan, String email, String phone, String country, String currency,
			String language) {
	}

	public record SettingsView(StoreDocument.Settings settings, Identity identity) {
	}

	public record PageView(String id, String name, String title, boolean visible, String content) {
	}

	// ------------------------------------------------------------------ R-01

	public SettingsView get(StoreDocument store) {
		StoreDocument.Identity i = store.getIdentity();
		return new SettingsView(store.getSettings(), new Identity(i.getName(), i.getSlogan(), i.getEmail(),
				i.getPhone(), i.getCountry(), i.getCurrency(), i.getLanguage()));
	}

	// ------------------------------------------------------------------ R-02

	public SettingsView general(StoreDocument store, String userId, GeneralRequest in, String ip, String agent) {
		List<FieldIssue> errors = new ArrayList<>();
		Update update = new Update();
		if (in.getNotificationEmail() != null) {
			String email = in.getNotificationEmail().trim().toLowerCase(Locale.ROOT);
			if (!email.isEmpty() && !EMAIL.matcher(email).matches()) {
				errors.add(new FieldIssue("notificationEmail", "must be a valid e-mail address"));
			}
			update.set("settings.notificationEmail", email);
		}
		if (in.getFooterText() != null) {
			if (in.getFooterText().length() > 300) {
				errors.add(new FieldIssue("footerText", "must be at most 300 characters"));
			}
			update.set("settings.footerText", in.getFooterText().trim());
		}
		if (in.getSocials() != null) {
			Map<String, String> socials = new HashMap<>();
			in.getSocials().forEach((key, value) -> {
				if (!SOCIAL_KEYS.contains(key)) {
					errors.add(new FieldIssue("socials." + key, "is not a supported network"));
				} else if (value != null && !value.isBlank()) {
					if (value.length() > 200) {
						errors.add(new FieldIssue("socials." + key, "must be at most 200 characters"));
					}
					socials.put(key, value.trim());
				}
			});
			update.set("settings.socials", socials);
		}
		return apply(store, userId, update, errors, ip, agent);
	}

	// ------------------------------------------------------------------ R-03

	public SettingsView commerce(StoreDocument store, String userId, CommerceRequest in, String ip, String agent) {
		List<FieldIssue> errors = new ArrayList<>();
		Update update = new Update();
		if (in.getTaxRate() != null) {
			if (in.getTaxRate().isNaN() || in.getTaxRate() < 0 || in.getTaxRate() > 100) {
				errors.add(new FieldIssue("taxRate", "must be between 0 and 100"));
			}
			update.set("settings.taxRate", in.getTaxRate());
		}
		if (in.getShippingFlatRate() != null) {
			if (in.getShippingFlatRate().isNaN() || in.getShippingFlatRate() < 0) {
				errors.add(new FieldIssue("shippingFlatRate", "must be 0 or more"));
			}
			update.set("settings.shippingFlatRate", in.getShippingFlatRate());
		}
		if (in.getFreeShippingOver() != null) {
			if (in.getFreeShippingOver().isNaN() || in.getFreeShippingOver() < 0) {
				errors.add(new FieldIssue("freeShippingOver", "must be 0 or more"));
			}
			update.set("settings.freeShippingOver", in.getFreeShippingOver());
		}
		if (in.getPickupEnabled() != null) {
			update.set("settings.pickupEnabled", in.getPickupEnabled());
		}
		if (in.getCheckoutStyle() != null) {
			if (!CHECKOUT_STYLES.contains(in.getCheckoutStyle())) {
				errors.add(new FieldIssue("checkoutStyle", "must be one-page or three-step"));
			}
			update.set("settings.checkoutStyle", in.getCheckoutStyle());
		}
		if (in.getPaymentMethods() != null) {
			Set<String> allowed = new HashSet<>();
			reference.document("payment-methods").forEach(n -> allowed.add(n.get("id").asText()));
			if (in.getPaymentMethods().isEmpty() || !allowed.containsAll(in.getPaymentMethods())) {
				errors.add(new FieldIssue("paymentMethods", "needs at least one method from the reference list"));
			}
			update.set("settings.paymentMethods", new ArrayList<>(new java.util.LinkedHashSet<>(
					in.getPaymentMethods())));
		}
		return apply(store, userId, update, errors, ip, agent);
	}

	// ------------------------------------------------------------------ R-04 … R-06

	public List<PageView> pages(StoreDocument store) {
		return view(store.getSettings(), store.getSettings().getLegal(), store.getSettings().getPageTitles());
	}

	private List<PageView> view(StoreDocument.Settings s, Map<String, String> legal, Map<String, String> titles) {
		Set<String> visible = new HashSet<>();
		List<String> order = new ArrayList<>();
		for (String name : s.getPages()) {
			String id = name.toLowerCase(Locale.ROOT);
			if (StaticPages.IDS.contains(id)) {
				visible.add(id);
				order.add(id);
			}
		}
		StaticPages.IDS.forEach(id -> {
			if (!order.contains(id)) {
				order.add(id);
			}
		});
		return order.stream().map(id -> new PageView(id, StaticPages.name(id),
				titles != null && titles.get(id) != null && !titles.get(id).isBlank() ? titles.get(id)
						: StaticPages.defaultTitle(id), visible.contains(id),
				legal == null ? "" : legal.getOrDefault(id, ""))).toList();
	}

	public PageView putPage(StoreDocument store, String userId, String pageId, PageRequest in, String ip,
			String agent) {
		String id = pageId == null ? "" : pageId.toLowerCase(Locale.ROOT);
		if (!StaticPages.IDS.contains(id)) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Page not found");
		}
		List<FieldIssue> errors = new ArrayList<>();
		Update update = new Update();
		if (in.getContent() == null) {
			errors.add(new FieldIssue("content", "is required"));
		} else {
			String clean = sanitizer.clean(in.getContent());
			if (clean.length() > MAX_PAGE_CHARS) {
				errors.add(new FieldIssue("content", "must be at most " + MAX_PAGE_CHARS + " characters"));
			}
			update.set("settings.legal." + id, clean);
		}
		if (in.getTitle() != null) {
			String title = in.getTitle().trim();
			if (title.length() > 80) {
				errors.add(new FieldIssue("title", "must be at most 80 characters"));
			}
			update.set("settings.pageTitles." + id, title);
		}
		if (in.getVisible() != null) {
			List<String> next = new ArrayList<>(store.getSettings().getPages());
			String name = StaticPages.name(id);
			next.removeIf(n -> n.equalsIgnoreCase(name));
			if (in.getVisible()) {
				next.add(insertAt(next, id), name);
			}
			update.set("settings.pages", next);
		}
		SettingsView view = apply(store, userId, update, errors, ip, agent);
		return view(view.settings(), view.settings().getLegal(), view.settings().getPageTitles()).stream()
				.filter(p -> p.id().equals(id)).findFirst().orElseThrow();
	}

	/** Keeps the default footer order when a page is switched back on. */
	private static int insertAt(List<String> names, String id) {
		int position = 0;
		for (String existing : names) {
			if (StaticPages.IDS.indexOf(existing.toLowerCase(Locale.ROOT)) < StaticPages.IDS.indexOf(id)) {
				position++;
			}
		}
		return Math.min(position, names.size());
	}

	public List<PageView> orderPages(StoreDocument store, String userId, PageOrderRequest in, String ip,
			String agent) {
		List<FieldIssue> errors = new ArrayList<>();
		List<String> names = new ArrayList<>();
		if (in.getPages() == null) {
			errors.add(new FieldIssue("pages", "is required"));
		} else {
			for (String raw : in.getPages()) {
				String id = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
				if (!StaticPages.IDS.contains(id) || names.contains(StaticPages.name(id))) {
					errors.add(new FieldIssue("pages", "must list each of " + StaticPages.IDS + " at most once"));
					break;
				}
				names.add(StaticPages.name(id));
			}
		}
		SettingsView view = apply(store, userId, new Update().set("settings.pages", names), errors, ip, agent);
		return view(view.settings(), view.settings().getLegal(), view.settings().getPageTitles());
	}

	// ------------------------------------------------------------------ shared

	private SettingsView apply(StoreDocument store, String userId, Update update, List<FieldIssue> errors, String ip,
			String agent) {
		if (!errors.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					errors.get(0).field() + ": " + errors.get(0).message(), errors);
		}
		if (!update.getUpdateObject().isEmpty()) {
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(store.getId()))),
					update.currentDate("updatedAt"), StoreDocument.class);
			audit.logStore(userId, store.getId(), store.getId(), AuditAction.SETTINGS_CHANGED, ip, agent);
		}
		return get(mongo.findById(store.getId(), StoreDocument.class));
	}
}
