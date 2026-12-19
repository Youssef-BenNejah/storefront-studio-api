package com.attia.advanced_auth_api.webhook;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the queued deliveries. A failed try (network error, non-2xx) is retried with exponential back-off
 * ({@code backoffBase × 4^(n-1)}, capped at six hours) until {@code maxAttempts}; then the delivery is {@code failed}.
 * The sweep claims one delivery at a time with a lease, so two nodes never send the same one twice.
 */
@Component
public class WebhookDispatcher {
	private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);
	private static final Duration LEASE = Duration.ofSeconds(60);
	private static final long MAX_BACKOFF_SECONDS = 6 * 3600;

	private final MongoTemplate mongo;
	private final WebhookService service;
	private final WebhookUrlGuard guard;
	private final WebhookProperties props;
	private final Executor executor;

	public WebhookDispatcher(MongoTemplate mongo, WebhookService service, WebhookUrlGuard guard,
			WebhookProperties props, @Qualifier("jobTaskExecutor") Executor executor) {
		this.mongo = mongo;
		this.service = service;
		this.guard = guard;
		this.props = props;
		this.executor = executor;
	}

	@Scheduled(fixedDelayString = "${webhooks.poll-ms:2000}", initialDelayString = "${webhooks.poll-ms:2000}")
	public void sweep() {
		for (int i = 0; i < 50; i++) {
			WebhookDeliveryDocument next = claim();
			if (next == null) {
				return;
			}
			executor.execute(() -> deliver(next));
		}
	}

	@Scheduled(cron = "0 17 3 * * *")
	public void purge() {
		Instant cutoff = Instant.now().minus(Duration.ofDays(props.getRetentionDays()));
		mongo.remove(Query.query(Criteria.where("createdAt").lt(cutoff).and("state")
				.ne(WebhookDeliveryDocument.PENDING)), WebhookDeliveryDocument.class);
	}

	private WebhookDeliveryDocument claim() {
		Instant now = Instant.now();
		Criteria due = new Criteria().andOperator(Criteria.where("state").is(WebhookDeliveryDocument.PENDING)
				.and("nextAttemptAt").lte(now), new Criteria().orOperator(Criteria.where("lockedUntil").is(null),
						Criteria.where("lockedUntil").lt(now)));
		return mongo.findAndModify(Query.query(due).with(org.springframework.data.domain.Sort.by("nextAttemptAt")),
				new Update().set("lockedUntil", now.plus(LEASE)), FindAndModifyOptions.options().returnNew(true),
				WebhookDeliveryDocument.class);
	}

	/** Public for tests that drive a delivery by hand. */
	public void deliver(WebhookDeliveryDocument delivery) {
		WebhookEndpointDocument endpoint = mongo.findById(delivery.getEndpointId(), WebhookEndpointDocument.class);
		if (endpoint == null || !endpoint.isActive()) {
			finish(delivery, WebhookDeliveryDocument.FAILED, null, "The endpoint no longer exists", null);
			return;
		}
		Integer status = null;
		String error = null;
		try {
			URI uri = guard.check(endpoint.getUrl());
			long timestamp = Instant.now().getEpochSecond();
			String secret = service.secretOf(endpoint);
			java.net.InetAddress pinned = guard.resolve(uri);
			java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
			headers.put("Content-Type", "application/json");
			headers.put("User-Agent", "StorefrontStudio-Webhooks/1");
			headers.put("X-Webhook-Id", delivery.getEventId());
			headers.put("X-Webhook-Event", delivery.getEvent());
			headers.put("X-Webhook-Timestamp", String.valueOf(timestamp));
			headers.put("X-Signature", WebhookSigner.sign(secret, timestamp, delivery.getPayload()));
			status = PinnedHttp.post(uri, pinned, headers, delivery.getPayload(), props.getTimeoutSeconds() * 1000);
			if (status >= 200 && status < 300) {
				finish(delivery, WebhookDeliveryDocument.SUCCEEDED, status, null, endpoint);
				return;
			}
			error = "The receiver answered HTTP " + status;
		} catch (Exception ex) {
			error = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());
		}
		retryOrFail(delivery, status, error, endpoint);
	}

	private void retryOrFail(WebhookDeliveryDocument delivery, Integer status, String error,
			WebhookEndpointDocument endpoint) {
		int attempts = delivery.getAttempts() + 1;
		if (attempts >= props.getMaxAttempts()) {
			delivery.setAttempts(attempts);
			finish(delivery, WebhookDeliveryDocument.FAILED, status, error, endpoint);
			return;
		}
		long wait = Math.min(MAX_BACKOFF_SECONDS, props.getBackoffBaseSeconds() * (long) Math.pow(4, attempts - 1));
		mongo.updateFirst(Query.query(Criteria.where("_id").is(delivery.getId())), new Update()
				.set("attempts", attempts).set("lastStatus", status).set("lastError", error)
				.set("nextAttemptAt", Instant.now().plusSeconds(wait)).unset("lockedUntil"),
				WebhookDeliveryDocument.class);
		log.info("Webhook {} to {} failed (attempt {}), retrying in {}s: {}", delivery.getEvent(),
				delivery.getEndpointId(), attempts, wait, error);
		touch(endpoint, status);
	}

	private void finish(WebhookDeliveryDocument delivery, String state, Integer status, String error,
			WebhookEndpointDocument endpoint) {
		int attempts = WebhookDeliveryDocument.SUCCEEDED.equals(state) ? delivery.getAttempts() + 1
				: Math.max(delivery.getAttempts(), 1);
		Update update = new Update().set("state", state).set("attempts", attempts).set("lastStatus", status)
				.set("lastError", error).unset("lockedUntil");
		if (WebhookDeliveryDocument.SUCCEEDED.equals(state)) {
			update.set("deliveredAt", Instant.now());
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(delivery.getId())), update,
				WebhookDeliveryDocument.class);
		touch(endpoint, status);
	}

	private void touch(WebhookEndpointDocument endpoint, Integer status) {
		if (endpoint != null) {
			mongo.updateFirst(Query.query(Criteria.where("_id").is(endpoint.getId())), new Update()
					.set("lastDeliveryAt", Date.from(Instant.now())).set("lastStatus", status),
					WebhookEndpointDocument.class);
		}
	}
}
