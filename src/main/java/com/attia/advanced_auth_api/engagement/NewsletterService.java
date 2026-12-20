package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.catalog.ProductCsv;
import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.util.AppSecrets;
import com.attia.advanced_auth_api.webhook.WebhookService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * T-50 / T-51: newsletter with double opt-in. A sign-up only creates a {@code pending} row and sends a link; the
 * subscription starts when the link is opened. The links are signed, so no token has to be stored.
 */
@Service
public class NewsletterService {
	static final String LABEL = "newsletter";
	static final Duration CONFIRM_TTL = Duration.ofDays(7);
	static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
	static final Set<String> SOURCES = Set.of("footer", "section", "popup");
	public static final Set<String> STATUSES = Set.of("pending", "confirmed", "unsubscribed", "bounced");

	public record SubscriberView(String id, String email, String status, String source, Instant confirmedAt,
			Instant createdAt) {
	}

	private final MongoTemplate mongo;
	private final AppSecrets secrets;
	private final MailService mail;
	private final AppProperties app;
	private final WebhookService webhooks;

	public NewsletterService(MongoTemplate mongo, AppSecrets secrets, MailService mail, AppProperties app,
			WebhookService webhooks) {
		this.mongo = mongo;
		this.secrets = secrets;
		this.mail = mail;
		this.app = app;
		this.webhooks = webhooks;
	}

	/** T-50. Answers the same whether or not the address was known, so it cannot be used to probe the list. */
	public void subscribe(StoreDocument store, String rawEmail, String rawSource) {
		String email = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
		if (!EMAIL.matcher(email).matches() || email.length() > 254) {
			throw new Issues().add("email", "must be a valid e-mail address").asException();
		}
		String source = rawSource == null || rawSource.isBlank() ? "footer" : rawSource.trim().toLowerCase(Locale.ROOT);
		if (!SOURCES.contains(source)) {
			throw new Issues().add("source", "must be footer, section or popup").asException();
		}
		Instant now = Instant.now();
		NewsletterSubscriberDocument existing = mongo.findOne(Query.query(Criteria.where("storeId")
				.is(store.getId()).and("email").is(email)), NewsletterSubscriberDocument.class);
		if (existing != null && NewsletterSubscriberDocument.CONFIRMED.equals(existing.getStatus())) {
			return;
		}
		try {
			if (existing == null) {
				mongo.insert(NewsletterSubscriberDocument.builder().storeId(store.getId()).email(email)
						.status(NewsletterSubscriberDocument.PENDING).source(source).createdAt(now).updatedAt(now)
						.build());
			} else {
				mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(existing.getId()))),
						new Update().set("status", NewsletterSubscriberDocument.PENDING).set("source", source)
								.set("updatedAt", now), NewsletterSubscriberDocument.class);
			}
		} catch (DuplicateKeyException ex) {
			// two sign-ups at once: the row exists, the mail below is all that is left to do
		}
		mail.sendNewsletterConfirmation(email, store.getIdentity().getName(), link(store, "confirm", email,
				CONFIRM_TTL));
	}

	/** T-51: confirm. */
	public Map<String, Object> confirm(StoreDocument store, String token) {
		String email = open(store, token, "confirm");
		NewsletterSubscriberDocument row = mongo.findOne(Query.query(Criteria.where("storeId").is(store.getId())
				.and("email").is(email)), NewsletterSubscriberDocument.class);
		if (row == null || NewsletterSubscriberDocument.UNSUBSCRIBED.equals(row.getStatus())
				|| NewsletterSubscriberDocument.BOUNCED.equals(row.getStatus())) {
			throw invalidLink();
		}
		if (!NewsletterSubscriberDocument.CONFIRMED.equals(row.getStatus())) {
			Instant now = Instant.now();
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(row.getId()))), new Update()
					.set("status", NewsletterSubscriberDocument.CONFIRMED).set("confirmedAt", now)
					.set("updatedAt", now), NewsletterSubscriberDocument.class);
			webhooks.emit(store.getId(), "newsletter.subscribed", Map.of("email", email, "source",
					row.getSource() == null ? "footer" : row.getSource()));
		}
		return Map.of("status", NewsletterSubscriberDocument.CONFIRMED);
	}

	/** T-51: unsubscribe (the link also lives in every newsletter). */
	public Map<String, Object> unsubscribe(StoreDocument store, String token) {
		String email = open(store, token, "unsub");
		mongo.updateFirst(Query.query(Criteria.where("storeId").is(store.getId()).and("email").is(email)),
				new Update().set("status", NewsletterSubscriberDocument.UNSUBSCRIBED).set("unsubscribedAt",
						Instant.now()).set("updatedAt", Instant.now()), NewsletterSubscriberDocument.class);
		return Map.of("status", NewsletterSubscriberDocument.UNSUBSCRIBED);
	}

	/** The signed link a newsletter footer carries. */
	public String unsubscribeLink(StoreDocument store, String email) {
		return link(store, "unsub", email, Duration.ofDays(3650));
	}

	private String link(StoreDocument store, String purpose, String email, Duration ttl) {
		String payload = String.join("|", purpose, store.getId(), email, String.valueOf(Instant.now().plus(ttl)
				.getEpochSecond()));
		String path = "confirm".equals(purpose) ? "confirm" : "unsubscribe";
		return app.getFrontendBaseUrl() + "/site/" + store.getId() + "/newsletter/" + path + "?token="
				+ secrets.sign(LABEL, payload);
	}

	private String open(StoreDocument store, String token, String purpose) {
		String payload = secrets.verify(LABEL, token);
		String[] parts = payload == null ? new String[0] : payload.split("\\|", 4);
		if (parts.length != 4 || !purpose.equals(parts[0]) || !store.getId().equals(parts[1])) {
			throw invalidLink();
		}
		try {
			if (Instant.ofEpochSecond(Long.parseLong(parts[3])).isBefore(Instant.now())) {
				throw invalidLink();
			}
		} catch (NumberFormatException ex) {
			throw invalidLink();
		}
		return parts[2];
	}

	private static ApiException invalidLink() {
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.TOKEN_INVALID,
				"This link is invalid or has expired");
	}

	// ------------------------------------------------------------------ admin inbox

	public Page<SubscriberView> list(String storeId, String status, String q, Pageable pageable) {
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (status != null && !status.isBlank()) {
			if (!STATUSES.contains(status)) {
				throw new Issues().add("status", "must be pending, confirmed, unsubscribed or bounced")
						.asException();
			}
			criteria = criteria.and("status").is(status);
		}
		if (q != null && !q.isBlank()) {
			criteria = criteria.and("email").regex(Pattern.quote(q.trim().toLowerCase(Locale.ROOT)));
		}
		Query query = Query.query(criteria);
		long total = mongo.count(query, NewsletterSubscriberDocument.class);
		List<SubscriberView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "createdAt"))),
				NewsletterSubscriberDocument.class).stream().map(s -> new SubscriberView(s.getId(), s.getEmail(),
						s.getStatus(), s.getSource(), s.getConfirmedAt(), s.getCreatedAt())).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public void delete(String storeId, String id) {
		long removed = ObjectId.isValid(id) ? mongo.remove(Query.query(Criteria.where("_id").is(new ObjectId(id))
				.and("storeId").is(storeId)), NewsletterSubscriberDocument.class).getDeletedCount() : 0;
		if (removed == 0) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Subscriber not found");
		}
	}

	/** CSV of the confirmed subscribers, for the owner's mailing tool. */
	public byte[] exportConfirmed(String storeId) {
		StringBuilder csv = new StringBuilder("email,source,confirmedAt\n");
		mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("status")
				.is(NewsletterSubscriberDocument.CONFIRMED)).with(Sort.by("email")),
				NewsletterSubscriberDocument.class).forEach(s -> csv.append(ProductCsv.cell(s.getEmail())).append(',')
						.append(s.getSource()).append(',').append(s.getConfirmedAt())
						.append('\n'));
		return csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
	}
}
