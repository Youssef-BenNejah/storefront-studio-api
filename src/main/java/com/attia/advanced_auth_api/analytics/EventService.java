package com.attia.advanced_auth_api.analytics;

import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * T-60: the batched beacon. The whole batch is checked first and refused with 400 when anything is wrong; a visitor
 * who sends {@code DNT: 1} or {@code Sec-GPC: 1} is answered 204 and nothing is stored. No IP address, user agent or
 * account is kept, only the random {@code sessionId} the browser chose.
 */
@Service
public class EventService {
	public static final Set<String> TYPES = Set.of("page_view", "product_view", "add_to_cart", "begin_checkout",
			"purchase", "search");
	static final int MAX_EVENTS = 50;
	static final Pattern SESSION = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
	static final Pattern BOT = Pattern.compile("(?i)bot|crawl|spider|slurp|headless|lighthouse|preview");
	/** Events may be this old or this far in the future (clock skew, a queue flushed after being offline). */
	static final Duration PAST = Duration.ofHours(24);
	static final Duration FUTURE = Duration.ofMinutes(5);

	public record EventIn(String type, String path, String productId, Double value, String at) {
	}

	public record Batch(String sessionId, String referrer, List<EventIn> events) {
	}

	private final MongoTemplate mongo;

	public EventService(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/** @return how many events were stored (0 for DNT, bots and empty batches that passed validation) */
	public int ingest(StoreDocument store, Batch batch, boolean doNotTrack, String userAgent) {
		List<FieldIssue> problems = validate(batch);
		if (!problems.isEmpty()) {
			Issues issues = new Issues();
			problems.forEach(p -> issues.add(p.field(), p.message()));
			throw issues.asException();
		}
		if (doNotTrack || (userAgent != null && BOT.matcher(userAgent).find())) {
			return 0;
		}
		Instant now = Instant.now();
		String device = device(userAgent);
		String referrer = host(batch.referrer());
		List<AnalyticsEventDocument> docs = new ArrayList<>();
		for (int i = 0; i < batch.events().size(); i++) {
			EventIn in = batch.events().get(i);
			docs.add(AnalyticsEventDocument.builder().storeId(store.getId()).type(in.type()).sessionId(batch
					.sessionId()).path(cleanPath(in.path())).productId(in.productId()).value(in.value())
					// the referrer belongs to the visit's first event only
					.referrer(i == 0 ? referrer : null).device(device).at(at(in.at(), now)).build());
		}
		mongo.insert(docs, AnalyticsEventDocument.class);
		return docs.size();
	}

	static List<FieldIssue> validate(Batch batch) {
		List<FieldIssue> out = new ArrayList<>();
		if (batch == null) {
			out.add(new FieldIssue("body", "is required"));
			return out;
		}
		if (batch.sessionId() == null || !SESSION.matcher(batch.sessionId()).matches()) {
			out.add(new FieldIssue("sessionId", "must be 8 to 64 letters, digits, - or _"));
		}
		if (batch.events() == null || batch.events().isEmpty() || batch.events().size() > MAX_EVENTS) {
			out.add(new FieldIssue("events", "must hold between 1 and " + MAX_EVENTS + " events"));
			return out;
		}
		for (int i = 0; i < batch.events().size(); i++) {
			EventIn e = batch.events().get(i);
			String at = "events[" + i + "]";
			if (e == null || e.type() == null || !TYPES.contains(e.type())) {
				out.add(new FieldIssue(at + ".type", "must be one of " + String.join(", ", TYPES.stream().sorted()
						.toList())));
				continue;
			}
			if (e.path() != null && (e.path().length() > 300 || !e.path().startsWith("/"))) {
				out.add(new FieldIssue(at + ".path", "must start with / and be at most 300 characters"));
			}
			if (e.productId() != null && !ObjectId.isValid(e.productId())) {
				out.add(new FieldIssue(at + ".productId", "is not a valid product id"));
			}
			if (e.productId() == null && ("product_view".equals(e.type()) || "add_to_cart".equals(e.type()))) {
				out.add(new FieldIssue(at + ".productId", "is required for " + e.type()));
			}
			if (e.value() != null && (e.value().isNaN() || e.value() < 0 || e.value() > 10_000_000)) {
				out.add(new FieldIssue(at + ".value", "must be between 0 and 10000000"));
			}
			if (e.at() != null) {
				try {
					Instant.parse(e.at());
				} catch (DateTimeParseException ex) {
					out.add(new FieldIssue(at + ".at", "must be an ISO-8601 UTC time"));
				}
			}
		}
		return out;
	}

	/** The client's clock when it is plausible, the server's otherwise. */
	public static Instant at(String raw, Instant now) {
		if (raw == null) {
			return now;
		}
		Instant given = Instant.parse(raw);
		return given.isBefore(now.minus(PAST)) || given.isAfter(now.plus(FUTURE)) ? now : given;
	}

	public static String device(String userAgent) {
		if (userAgent == null || userAgent.isBlank()) {
			return null;
		}
		String ua = userAgent.toLowerCase(Locale.ROOT);
		if (ua.contains("ipad") || ua.contains("tablet") || (ua.contains("android") && !ua.contains("mobile"))) {
			return "tablet";
		}
		return ua.contains("mobi") || ua.contains("iphone") || ua.contains("android") ? "mobile" : "desktop";
	}

	/**
	 * Pages are counted by path only. A query string can carry a signed order link or a search the shopper typed,
	 * neither of which belongs in the analytics store.
	 */
	public static String cleanPath(String path) {
		if (path == null) {
			return null;
		}
		int cut = path.length();
		for (char c : new char[] {'?', '#'}) {
			int i = path.indexOf(c);
			if (i >= 0 && i < cut) {
				cut = i;
			}
		}
		return path.substring(0, cut);
	}

	/** Only the host of a referring page is kept (no path, no query, no fragment). */
	public static String host(String referrer) {
		if (referrer == null || referrer.isBlank() || referrer.length() > 500) {
			return null;
		}
		try {
			String host = URI.create(referrer.trim()).getHost();
			return host == null || host.length() > 100 ? null : host.toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException ex) {
			return null;
		}
	}
}
