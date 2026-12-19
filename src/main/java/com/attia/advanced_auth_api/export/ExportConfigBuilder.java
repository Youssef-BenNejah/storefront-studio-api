package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDesignRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

/**
 * Builds {@code store.config.json} (I-05) in the shape the frontend's standalone site loads ({@code Store} in
 * {@code types/store.ts}). It is the sanitised store: no password hash, no plain password, no team or member data,
 * no tokens, and the 2FA settings are dropped.
 */
@Component
public class ExportConfigBuilder {
	private final MongoTemplate mongo;
	private final StoreDesignRepository designs;
	private final MediaService media;
	private final ObjectMapper mapper;

	public ExportConfigBuilder(MongoTemplate mongo, StoreDesignRepository designs, MediaService media,
			ObjectMapper mapper) {
		this.mongo = mongo;
		this.designs = designs;
		this.media = media;
		this.mapper = mapper;
	}

	public ObjectNode build(StoreDocument store, boolean includeOrders) {
		String storeId = store.getId();
		ObjectNode root = mapper.createObjectNode();
		root.put("id", storeId);
		root.put("createdAt", store.getCreatedAt() == null ? 0 : store.getCreatedAt().toEpochMilli());
		root.put("status", "live");

		StoreDocument.Identity i = store.getIdentity();
		ObjectNode identity = root.putObject("identity");
		identity.put("name", i.getName());
		identity.put("slogan", nz(i.getSlogan()));
		identity.put("description", nz(i.getDescription()));
		identity.put("logoDataUrl", i.getLogoDataUrl());
		identity.put("logoMode", i.getLogoMode());
		identity.put("businessType", i.getBusinessType());
		identity.put("language", i.getLanguage());
		identity.put("currency", i.getCurrency());
		identity.put("country", nz(i.getCountry()));
		identity.put("email", nz(i.getEmail()));
		identity.put("phone", nz(i.getPhone()));
		identity.set("socials", mapper.valueToTree(i.getSocials() == null ? java.util.Map.of() : i.getSocials()));

		StoreDocument.Domain d = store.getDomain();
		ObjectNode domain = root.putObject("domain");
		domain.put("name", d.getName());
		domain.put("mode", "bought-through-platform".equals(d.getMode()) ? d.getMode() : "bought-elsewhere");
		if (d.getRegistrar() != null) {
			domain.put("registrar", d.getRegistrar());
		}
		domain.put("dnsStatus", d.getDnsStatus());
		domain.put("sslStatus", d.getSslStatus());

		DesignConfig design = store.getPublishedDesignVersion() == null ? null
				: designs.findByStoreIdAndVersion(storeId, store.getPublishedDesignVersion())
						.map(StoreDesignDocument::getConfig).orElse(null);
		root.set("design", mapper.valueToTree(design));

		// the admin block keeps its shape but carries no secret: the contact email only
		ObjectNode admin = root.putObject("admin");
		admin.put("email", store.getCredentials() != null && store.getCredentials().getEmail() != null
				? store.getCredentials().getEmail() : nz(i.getEmail()));
		admin.put("fullName", "");
		admin.put("passwordHash", "");
		admin.put("initialPasswordPlain", "");

		ObjectNode catalog = root.putObject("catalog");
		catalog.set("categories", categories(storeId));
		catalog.set("products", products(storeId, i.getBusinessType()));

		root.set("orders", includeOrders ? orders(storeId) : mapper.createArrayNode());
		root.set("customers", includeOrders ? customers(storeId) : mapper.createArrayNode());
		root.set("settings", settings(store));
		return root;
	}

	private ObjectNode settings(StoreDocument store) {
		StoreDocument.Settings s = store.getSettings();
		ObjectNode out = mapper.createObjectNode();
		out.put("taxRate", s.getTaxRate());
		out.put("shippingFlatRate", s.getShippingFlatRate());
		out.put("freeShippingOver", s.getFreeShippingOver());
		out.put("pickupEnabled", s.isPickupEnabled());
		out.set("paymentMethods", mapper.valueToTree(s.getPaymentMethods()));
		out.set("pages", mapper.valueToTree(s.getPages()));
		out.put("footerText", nz(s.getFooterText()));
		out.set("socials", mapper.valueToTree(s.getSocials() == null ? java.util.Map.of() : s.getSocials()));
		out.put("notificationEmail", nz(s.getNotificationEmail()));
		out.put("checkoutStyle", s.getCheckoutStyle() == null ? "one-page" : s.getCheckoutStyle());
		ArrayNode discounts = out.putArray("discounts");
		for (DiscountDocument discount : mongo.find(Query.query(Criteria.where("storeId").is(store.getId())),
				DiscountDocument.class)) {
			ObjectNode node = discounts.addObject();
			node.put("id", discount.getId());
			node.put("code", discount.getCode());
			node.put("type", discount.getType());
			node.put("value", discount.getValue() == null ? 0 : discount.getValue().doubleValue());
			node.put("minimum", discount.getMinimum() == null ? 0 : discount.getMinimum().doubleValue());
			if (discount.getExpiresAt() == null) {
				node.putNull("expiresAt");
			} else {
				node.put("expiresAt", discount.getExpiresAt().toEpochMilli());
			}
			node.put("usageLimit", discount.getUsageLimit());
			node.put("used", discount.getUsed());
			node.put("active", discount.isActive());
		}
		out.set("legal", mapper.valueToTree(s.getLegal() == null ? java.util.Map.of() : s.getLegal()));
		out.putArray("team");
		out.put("twoFactor", false);
		out.putArray("designHistory");
		return out;
	}

	private ArrayNode categories(String storeId) {
		ArrayNode out = mapper.createArrayNode();
		List<CategoryDocument> list = mongo.find(Query.query(Criteria.where("storeId").is(storeId))
				.with(Sort.by("position")), CategoryDocument.class);
		for (CategoryDocument c : list) {
			ObjectNode node = out.addObject();
			node.put("id", c.getId());
			node.put("slug", c.getSlug());
			node.put("name", c.getName());
			node.put("description", nz(c.getDescription()));
			node.set("art", art(c.getArt(), null, "home-decor"));
			node.put("visible", c.isVisible());
		}
		return out;
	}

	private ArrayNode products(String storeId, String businessType) {
		ArrayNode out = mapper.createArrayNode();
		List<ProductDocument> list = mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("deletedAt")
				.is(null)).with(Sort.by("createdAt")), ProductDocument.class);
		for (ProductDocument p : list) {
			ObjectNode node = out.addObject();
			node.put("id", p.getId());
			node.put("slug", p.getSlug());
			node.put("title", p.getTitle());
			node.put("description", nz(p.getDescription()));
			node.put("price", p.getPrice() == null ? 0 : p.getPrice().doubleValue());
			if (p.getCompareAtPrice() == null) {
				node.putNull("compareAtPrice");
			} else {
				node.put("compareAtPrice", p.getCompareAtPrice().doubleValue());
			}
			node.put("stock", p.getStock());
			node.put("sku", nz(p.getSku()));
			node.put("categoryId", nz(p.getCategoryId()));
			ArrayNode images = node.putArray("images");
			for (ProductDocument.Image image : p.getImages()) {
				images.add(art(image.getArt(), image.getUrl(), businessType));
			}
			node.set("tags", mapper.valueToTree(p.getTags()));
			node.put("rating", p.getRating());
			node.put("reviewCount", p.getReviewCount());
			node.set("variants", mapper.valueToTree(p.getVariants()));
			node.put("status", "active".equals(p.getStatus()) ? "active" : "draft");
			node.put("seoTitle", nz(p.getSeoTitle()));
			node.put("seoDescription", nz(p.getSeoDescription()));
		}
		return out;
	}

	private ObjectNode art(com.attia.advanced_auth_api.catalog.ArtDescriptor art, String url, String fallbackKind) {
		ObjectNode node = mapper.createObjectNode();
		node.put("kind", art == null || art.getKind() == null ? fallbackKind : art.getKind());
		node.put("variant", art == null ? 0 : art.getVariant());
		node.put("view", art == null ? 0 : art.getView());
		List<String> colors = art == null || art.getColors() == null ? List.of() : art.getColors();
		ArrayNode palette = node.putArray("colors");
		for (int n = 0; n < 3; n++) {
			palette.add(n < colors.size() ? colors.get(n) : List.of("#111111", "#888888", "#eeeeee").get(n));
		}
		String src = url != null ? media.absolute(url) : art == null ? null : art.getSrc();
		if (src != null) {
			node.put("src", src);
		}
		return node;
	}

	private ArrayNode orders(String storeId) {
		ArrayNode out = mapper.createArrayNode();
		for (OrderDocument o : mongo.find(Query.query(Criteria.where("storeId").is(storeId))
				.with(Sort.by("seq")), OrderDocument.class)) {
			ObjectNode node = out.addObject();
			node.put("id", o.getId());
			node.put("number", o.getNumber());
			node.put("createdAt", o.getPlacedAt() == null ? 0 : o.getPlacedAt().toEpochMilli());
			node.put("customerId", nz(o.getCustomerId()));
			node.put("customerName", nz(o.getCustomerName()));
			node.put("email", nz(o.getEmail()));
			node.put("phone", nz(o.getPhone()));
			ArrayNode lines = node.putArray("lines");
			for (OrderDocument.Line l : o.getLines()) {
				ObjectNode line = lines.addObject();
				line.put("productId", l.getProductId());
				line.put("title", l.getTitle());
				line.put("price", l.getPrice() == null ? 0 : l.getPrice().doubleValue());
				line.put("quantity", l.getQuantity());
				line.set("selections", mapper.valueToTree(l.getSelections()));
			}
			node.put("status", o.getStatus());
			node.put("paymentMethod", nz(o.getPaymentMethod()));
			node.put("paymentStatus", nz(o.getPaymentStatus()));
			ObjectNode address = node.putObject("shippingAddress");
			OrderDocument.ShippingAddress a = o.getShippingAddress();
			address.put("address", a == null ? "" : nz(a.getAddress()));
			address.put("city", a == null ? "" : nz(a.getCity()));
			address.put("country", a == null ? "" : nz(a.getCountry()));
			address.put("postalCode", a == null ? "" : nz(a.getPostalCode()));
			node.put("subtotal", num(o.getSubtotal()));
			node.put("discount", num(o.getDiscount()));
			node.put("shipping", num(o.getShipping()));
			node.put("tax", num(o.getTax()));
			node.put("total", num(o.getTotal()));
			if (o.getCoupon() != null) {
				node.put("coupon", o.getCoupon());
			}
			ArrayNode timeline = node.putArray("timeline");
			for (OrderDocument.TimelineEntry t : o.getTimeline()) {
				ObjectNode entry = timeline.addObject();
				entry.put("status", t.getStatus());
				entry.put("at", t.getAt() == null ? 0 : t.getAt().toEpochMilli());
				entry.put("note", nz(t.getNote()));
			}
			node.put("internalNote", nz(o.getInternalNote()));
			if (o.getTrackingNumber() != null) {
				node.put("trackingNumber", o.getTrackingNumber());
			}
		}
		return out;
	}

	private ArrayNode customers(String storeId) {
		ArrayNode out = mapper.createArrayNode();
		for (CustomerDocument c : mongo.find(Query.query(Criteria.where("storeId").is(storeId)),
				CustomerDocument.class)) {
			ObjectNode node = out.addObject();
			node.put("id", c.getId());
			node.put("name", nz(c.getName()));
			node.put("email", nz(c.getEmail()));
			node.put("phone", nz(c.getPhone()));
			node.put("createdAt", c.getCreatedAt() == null ? 0 : c.getCreatedAt().toEpochMilli());
			node.put("address", nz(c.getAddress()));
		}
		return out;
	}

	private static double num(java.math.BigDecimal value) {
		return value == null ? 0 : value.doubleValue();
	}

	private static String nz(String value) {
		return value == null ? "" : value;
	}
}
