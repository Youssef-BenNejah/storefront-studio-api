package com.attia.advanced_auth_api.webhook;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.util.AppSecrets;
import com.attia.advanced_auth_api.util.TokenHasher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

/**
 * R-30 … R-32 and the outbound event feed (BACKEND-API.md section 5.W). {@link #emit} never throws and never blocks
 * the caller: it only writes one pending delivery per subscribed endpoint; {@link WebhookDispatcher} sends them.
 */
@Service
public class WebhookService {
	private static final Logger log = LoggerFactory.getLogger(WebhookService.class);
	static final String SECRET_LABEL = "webhook-secret";
	public static final List<String> EVENTS = List.of("store.created", "store.live", "store.suspended",
			"store.deleted", "design.published", "domain.dns_verified", "domain.ssl_issued", "order.created",
			"order.status_changed", "order.paid", "order.refunded", "product.created", "product.updated",
			"product.deleted", "product.low_stock", "customer.created", "newsletter.subscribed", "review.created",
			"export.ready");

	public record EndpointView(String id, String url, List<String> events, boolean active, String secretHint,
			Instant createdAt, Instant lastDeliveryAt, Integer lastStatus) {
	}

	public record Created(EndpointView endpoint, String secret) {
	}

	public record DeliveryView(String id, String eventId, String event, String state, int attempts,
			Integer lastStatus, String lastError, Instant nextAttemptAt, Instant createdAt, Instant deliveredAt) {
	}

	private final MongoTemplate mongo;
	private final AppSecrets secrets;
	private final WebhookUrlGuard guard;
	private final WebhookProperties props;
	private final AuditService audit;
	private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
			.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	public WebhookService(MongoTemplate mongo, AppSecrets secrets, WebhookUrlGuard guard, WebhookProperties props,
			AuditService audit) {
		this.mongo = mongo;
		this.secrets = secrets;
		this.guard = guard;
		this.props = props;
		this.audit = audit;
	}

	// ------------------------------------------------------------------ R-30 … R-32

	public List<EndpointView> list(String storeId) {
		return mongo.find(Query.query(Criteria.where("storeId").is(storeId)).with(Sort.by("createdAt")),
				WebhookEndpointDocument.class).stream().map(WebhookService::view).toList();
	}

	public Created create(String storeId, String userId, String url, List<String> events, String ip, String agent) {
		Issues issues = new Issues();
		Set<String> chosen = new LinkedHashSet<>();
		if (events == null || events.isEmpty()) {
			issues.add("events", "choose at least one event, or *");
		} else {
			for (String event : events) {
				String name = event == null ? "" : event.trim();
				if (!"*".equals(name) && !EVENTS.contains(name)) {
					issues.add("events", "unknown event: " + name);
				} else {
					chosen.add(name);
				}
			}
		}
		issues.throwIfAny();
		guard.check(url);
		if (mongo.count(Query.query(Criteria.where("storeId").is(storeId)), WebhookEndpointDocument.class)
				>= props.getMaxEndpoints()) {
			throw new Issues().add("url", "at most " + props.getMaxEndpoints() + " endpoints per store")
					.asException();
		}
		String secret = "whsec_" + TokenHasher.newOpaqueToken();
		WebhookEndpointDocument saved = mongo.insert(WebhookEndpointDocument.builder().storeId(storeId)
				.url(url.trim()).events(new ArrayList<>(chosen)).secretEnc(secrets.encrypt(SECRET_LABEL, secret))
				.secretHint("…" + secret.substring(secret.length() - 4)).createdBy(userId).createdAt(Instant.now())
				.build());
		audit.logEvent("USER", userId, storeId, AuditAction.WEBHOOK_CREATED, "webhook", saved.getId(),
				Map.of("url", saved.getUrl(), "events", saved.getEvents()), ip, agent);
		return new Created(view(saved), secret);
	}

	public void delete(String storeId, String userId, String endpointId, String ip, String agent) {
		WebhookEndpointDocument endpoint = require(storeId, endpointId);
		mongo.remove(endpoint);
		mongo.remove(Query.query(Criteria.where("endpointId").is(endpointId).and("state")
				.is(WebhookDeliveryDocument.PENDING)), WebhookDeliveryDocument.class);
		audit.logEvent("USER", userId, storeId, AuditAction.WEBHOOK_DELETED, "webhook", endpointId, null, ip, agent);
	}

	public Page<DeliveryView> deliveries(String storeId, String endpointId, Pageable pageable) {
		require(storeId, endpointId);
		Query query = Query.query(Criteria.where("storeId").is(storeId).and("endpointId").is(endpointId));
		long total = mongo.count(query, WebhookDeliveryDocument.class);
		List<DeliveryView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "createdAt"))), WebhookDeliveryDocument.class)
				.stream().map(d -> new DeliveryView(d.getId(), d.getEventId(), d.getEvent(), d.getState(),
						d.getAttempts(), d.getLastStatus(), d.getLastError(), d.getNextAttemptAt(),
						d.getCreatedAt(), d.getDeliveredAt())).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	private WebhookEndpointDocument require(String storeId, String endpointId) {
		WebhookEndpointDocument endpoint = ObjectId.isValid(endpointId)
				? mongo.findOne(Query.query(Criteria.where("_id").is(new ObjectId(endpointId)).and("storeId")
						.is(storeId)), WebhookEndpointDocument.class) : null;
		if (endpoint == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Webhook not found");
		}
		return endpoint;
	}

	static EndpointView view(WebhookEndpointDocument e) {
		return new EndpointView(e.getId(), e.getUrl(), e.getEvents(), e.isActive(), e.getSecretHint(),
				e.getCreatedAt(), e.getLastDeliveryAt(), e.getLastStatus());
	}

	// ------------------------------------------------------------------ outbound events

	/** Queues {@code type} for every active endpoint of the store that subscribed to it. Safe to call anywhere. */
	public void emit(String storeId, String type, Map<String, Object> data) {
		try {
			List<WebhookEndpointDocument> endpoints = mongo.find(Query.query(Criteria.where("storeId").is(storeId)
					.and("active").is(true)), WebhookEndpointDocument.class);
			if (endpoints.isEmpty()) {
				return;
			}
			Instant now = Instant.now();
			for (WebhookEndpointDocument endpoint : endpoints) {
				if (!endpoint.getEvents().contains("*") && !endpoint.getEvents().contains(type)) {
					continue;
				}
				String eventId = UUID.randomUUID().toString();
				Map<String, Object> envelope = new LinkedHashMap<>();
				envelope.put("id", eventId);
				envelope.put("type", type);
				envelope.put("storeId", storeId);
				envelope.put("createdAt", now);
				envelope.put("data", data);
				mongo.insert(WebhookDeliveryDocument.builder().storeId(storeId).endpointId(endpoint.getId())
						.eventId(eventId).event(type).payload(mapper.writeValueAsString(envelope))
						.state(WebhookDeliveryDocument.PENDING).nextAttemptAt(now).createdAt(now).build());
			}
		} catch (JsonProcessingException | RuntimeException ex) {
			log.warn("Could not queue webhook event {} for store {}: {}", type, storeId, ex.toString());
		}
	}

	String secretOf(WebhookEndpointDocument endpoint) {
		return secrets.decrypt(SECRET_LABEL, endpoint.getSecretEnc());
	}
}
