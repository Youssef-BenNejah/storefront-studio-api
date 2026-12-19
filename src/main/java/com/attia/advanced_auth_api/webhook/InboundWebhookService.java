package com.attia.advanced_auth_api.webhook;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.order.OrderDocument;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * What the signed provider calls do. Every handler is idempotent on the provider's event id and answers 200 for an
 * event it does not act on, so a provider is never made to retry something we deliberately ignore.
 */
@Service
public class InboundWebhookService {
	private final MongoTemplate mongo;
	private final WebhookService webhooks;

	public InboundWebhookService(MongoTemplate mongo, WebhookService webhooks) {
		this.mongo = mongo;
		this.webhooks = webhooks;
	}

	private static String text(JsonNode json, String field) {
		JsonNode node = json.get(field);
		return node == null || node.isNull() ? null : node.asText();
	}

	/** True when this event is new; false when the provider already delivered it. */
	private boolean firstTime(String provider, String kind, JsonNode json) {
		String eventId = text(json, "id");
		if (eventId == null || eventId.isBlank() || eventId.length() > 120) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "id: the event id is required");
		}
		try {
			mongo.insert(InboundEventDocument.builder().provider(provider).kind(kind).eventId(eventId)
					.receivedAt(Instant.now()).build());
			return true;
		} catch (DuplicateKeyException ex) {
			return false;
		}
	}

	private static Map<String, Object> result(boolean applied, String note) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("applied", applied);
		out.put("note", note);
		return out;
	}

	// ------------------------------------------------------------------ W-10

	/** {@code { id, event: payment.succeeded|payment.failed|payment.refunded, storeId, orderNumber }}. */
	public Map<String, Object> payment(String provider, JsonNode json) {
		boolean fresh = firstTime(provider, "payments", json);
		if (!fresh) {
			return result(false, "duplicate");
		}
		String event = text(json, "event");
		String storeId = text(json, "storeId");
		String number = text(json, "orderNumber");
		if (event == null || storeId == null || number == null || !ObjectId.isValid(storeId)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
					"event, storeId and orderNumber are required");
		}
		String normalised = number.startsWith("#") ? number : "#" + number;
		OrderDocument order = mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("number")
				.is(normalised)), OrderDocument.class);
		if (order == null) {
			return result(false, "unknown order");
		}
		String paymentStatus;
		switch (event) {
			case "payment.succeeded" -> paymentStatus = "paid";
			case "payment.refunded" -> paymentStatus = "refunded";
			case "payment.failed" -> paymentStatus = null;
			default -> {
				return result(false, "ignored event");
			}
		}
		Update update = new Update().push("timeline", new OrderDocument.TimelineEntry(order.getStatus(),
				Instant.now(), "Payment " + event.substring("payment.".length()) + " (" + provider + ")", null));
		if (paymentStatus != null) {
			update.set("paymentStatus", paymentStatus);
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(order.getId()))), update,
				OrderDocument.class);
		if ("paid".equals(paymentStatus)) {
			webhooks.emit(storeId, "order.paid", Map.of("orderId", order.getId(), "number", order.getNumber()));
		} else if ("refunded".equals(paymentStatus)) {
			webhooks.emit(storeId, "order.refunded", Map.of("orderId", order.getId(), "number",
					order.getNumber()));
		}
		return result(true, event);
	}

	// ------------------------------------------------------------------ W-11

	/** {@code { id, event: dns.verified|ssl.issued, domain }}: the registrar or DNS host reports progress. */
	public Map<String, Object> domain(String provider, JsonNode json) {
		if (!firstTime(provider, "domains", json)) {
			return result(false, "duplicate");
		}
		String event = text(json, "event");
		String domain = text(json, "domain");
		if (event == null || domain == null || domain.isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "event and domain are required");
		}
		Instant now = Instant.now();
		Update update;
		String emitted;
		switch (event) {
			case "dns.verified" -> {
				update = new Update().set("domain.dnsStatus", "verified").set("domain.verifiedAt", now);
				emitted = "domain.dns_verified";
			}
			case "ssl.issued" -> {
				update = new Update().set("domain.sslStatus", "issued").set("domain.sslIssuedAt", now);
				emitted = "domain.ssl_issued";
			}
			default -> {
				return result(false, "ignored event");
			}
		}
		var store = mongo.findAndModify(Query.query(Criteria.where("domainKey").is(domain.toLowerCase(Locale.ROOT))),
				update, com.attia.advanced_auth_api.store.StoreDocument.class);
		if (store == null) {
			return result(false, "unknown domain");
		}
		webhooks.emit(store.getId(), emitted, Map.of("domain", domain));
		return result(true, event);
	}

	// ------------------------------------------------------------------ W-12

	/** {@code { id, event: bounce|complaint, email }}: the address stops receiving newsletters everywhere. */
	public Map<String, Object> mail(String provider, JsonNode json) {
		if (!firstTime(provider, "mail", json)) {
			return result(false, "duplicate");
		}
		String event = text(json, "event");
		String email = text(json, "email");
		if (event == null || email == null || email.isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "event and email are required");
		}
		if (!"bounce".equals(event) && !"complaint".equals(event)) {
			return result(false, "ignored event");
		}
		long changed = mongo.updateMulti(Query.query(Criteria.where("email").is(email.trim().toLowerCase(Locale.ROOT))
				.and("status").ne("unsubscribed")), new Update().set("status", "bounced")
						.set("bouncedAt", Instant.now()).set("bounceReason", event), "newsletter_subscribers")
				.getModifiedCount();
		return result(true, event + ": " + changed + " subscription(s) stopped");
	}
}
