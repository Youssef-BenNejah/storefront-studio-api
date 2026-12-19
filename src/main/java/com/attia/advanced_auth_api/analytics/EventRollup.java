package com.attia.advanced_auth_api.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Turns raw beacon events into one {@link AnalyticsDailyDocument} per store and UTC day (the "daily rollup job") and
 * serves K-07 … K-10 from them. A rollup is recomputed from the events, never incremented, so running it twice for a
 * day gives the same numbers. Today is always computed live and never stored.
 */
@Service
public class EventRollup {
	/** Events of one visitor further apart than this start a new session. */
	static final long SESSION_GAP_MILLIS = 30 * 60 * 1000L;
	static final int TOP = 10;
	/** Visitor keys kept per day (and per funnel step); beyond it the day's counters stay exact, the union is a floor + surplus. */
	static final int DEFAULT_KEY_CAP = 50_000;
	private int keyCap = DEFAULT_KEY_CAP;

	private final MongoTemplate mongo;

	public EventRollup(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	/** Tests only: a small cap shows what a very busy day does without writing 50,000 events. */
	public void setKeyCap(int cap) {
		this.keyCap = cap;
	}

	// ------------------------------------------------------------------ computing one day

	/** The numbers of {@code day} (UTC), straight from the events. */
	public AnalyticsDailyDocument compute(String storeId, LocalDate day) {
		Date from = Date.from(day.atStartOfDay().toInstant(ZoneOffset.UTC));
		Date to = Date.from(day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
		Document window = new Document("storeId", storeId).append("at", new Document("$gte", from).append("$lt", to));
		AnalyticsDailyDocument out = AnalyticsDailyDocument.builder().storeId(storeId).date(day.toString())
				.computedAt(Instant.now()).build();

		Map<String, Long> perType = new HashMap<>();
		for (Document row : events(List.of(new Document("$match", window), new Document("$group",
				new Document("_id", "$type").append("n", new Document("$sum", 1)))))) {
			perType.put(row.getString("_id"), ((Number) row.get("n")).longValue());
		}
		if (perType.isEmpty()) {
			return out;
		}
		out.setPageViews(perType.getOrDefault("page_view", 0L));

		// visitors and sessions (30 minute gap), one pass over the sorted timestamps of each visitor
		long visitors = 0;
		long sessions = 0;
		List<String> keys = new ArrayList<>();
		for (Document row : events(List.of(new Document("$match", window), new Document("$sort",
				new Document("at", 1)), new Document("$group", new Document("_id", "$sessionId").append("times",
						new Document("$push", "$at")))))) {
			visitors++;
			if (keys.size() < keyCap) {
				keys.add(key(String.valueOf(row.get("_id"))));
			}
			long last = Long.MIN_VALUE;
			for (Object time : (List<?>) row.get("times")) {
				long at = ((Date) time).getTime();
				if (last == Long.MIN_VALUE || at - last > SESSION_GAP_MILLIS) {
					sessions++;
				}
				last = at;
			}
		}
		out.setVisitorKeys(keys);
		out.setVisitors(visitors);
		out.setSessions(sessions);

		Map<String, Set<String>> reached = distinctSessionsPerType(window);
		out.setProductViewers(reached.getOrDefault("product_view", Set.of()).size());
		out.setCartAdders(reached.getOrDefault("add_to_cart", Set.of()).size());
		out.setCheckoutStarters(reached.getOrDefault("begin_checkout", Set.of()).size());
		out.setPurchasers(reached.getOrDefault("purchase", Set.of()).size());
		Map<String, List<String>> stepKeys = new LinkedHashMap<>();
		reached.forEach((type, set) -> stepKeys.put(type, set.stream().limit(keyCap).toList()));
		out.setStepKeys(stepKeys);

		List<AnalyticsDailyDocument.PageCount> pages = new ArrayList<>();
		for (Document row : events(List.of(new Document("$match", new Document(window).append("type", "page_view")
				.append("path", new Document("$ne", null))), new Document("$group", new Document("_id", "$path")
						.append("n", new Document("$sum", 1))), new Document("$sort", new Document("n", -1)
								.append("_id", 1)), new Document("$limit", TOP)))) {
			pages.add(new AnalyticsDailyDocument.PageCount(row.getString("_id"), ((Number) row.get("n"))
					.longValue()));
		}
		out.setTopPages(pages);

		List<AnalyticsDailyDocument.ReferrerCount> referrers = new ArrayList<>();
		for (Document row : events(List.of(new Document("$match", new Document(window).append("referrer",
				new Document("$ne", null))), new Document("$group", new Document("_id", new Document("r",
						"$referrer").append("s", "$sessionId"))), new Document("$group", new Document("_id",
								"$_id.r").append("n", new Document("$sum", 1))), new Document("$sort",
										new Document("n", -1).append("_id", 1)), new Document("$limit", TOP)))) {
			referrers.add(new AnalyticsDailyDocument.ReferrerCount(row.getString("_id"), ((Number) row.get("n"))
					.longValue()));
		}
		out.setTopReferrers(referrers);

		Map<String, Long> devices = new LinkedHashMap<>();
		for (Document row : events(List.of(new Document("$match", new Document(window).append("device",
				new Document("$ne", null))), new Document("$group", new Document("_id", new Document("d",
						"$device").append("s", "$sessionId"))), new Document("$group", new Document("_id",
								"$_id.d").append("n", new Document("$sum", 1)))))) {
			devices.put(row.getString("_id"), ((Number) row.get("n")).longValue());
		}
		out.setDevices(devices);
		return out;
	}

	private Map<String, Set<String>> distinctSessionsPerType(Document window) {
		Map<String, Set<String>> out = new HashMap<>();
		for (Document row : events(List.of(new Document("$match", new Document(window).append("type",
				new Document("$in", List.of("product_view", "add_to_cart", "begin_checkout", "purchase")))),
				new Document("$group", new Document("_id", new Document("t", "$type").append("s", "$sessionId")))))) {
			Document id = (Document) row.get("_id");
			out.computeIfAbsent(id.getString("t"), k -> new java.util.HashSet<>()).add(key(String.valueOf(id.get("s"))));
		}
		return out;
	}

	/** A short one-way key: enough to tell visitors apart across days, useless to find a person. */
	public static String key(String sessionId) {
		try {
			byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(
					java.nio.charset.StandardCharsets.UTF_8));
			return java.util.HexFormat.of().formatHex(h, 0, 6);
		} catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private List<Document> events(List<Document> pipeline) {
		return mongo.getCollection("analytics_events").aggregate(pipeline).into(new ArrayList<>());
	}

	// ------------------------------------------------------------------ the job

	/** Stores (or replaces) the rollup of one past day. */
	public AnalyticsDailyDocument rollupDay(String storeId, LocalDate day) {
		AnalyticsDailyDocument computed = compute(storeId, day);
		Query key = Query.query(Criteria.where("storeId").is(storeId).and("date").is(day.toString()));
		Update update = new Update().set("visitors", computed.getVisitors()).set("sessions", computed.getSessions())
				.set("pageViews", computed.getPageViews()).set("productViewers", computed.getProductViewers())
				.set("cartAdders", computed.getCartAdders()).set("checkoutStarters", computed.getCheckoutStarters())
				.set("purchasers", computed.getPurchasers()).set("topPages", computed.getTopPages())
				.set("topReferrers", computed.getTopReferrers()).set("devices", computed.getDevices())
				.set("visitorKeys", computed.getVisitorKeys()).set("stepKeys", computed.getStepKeys())
				.set("computedAt", computed.getComputedAt());
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				return mongo.findAndModify(key, update, FindAndModifyOptions.options().upsert(true).returnNew(true),
						AnalyticsDailyDocument.class);
			} catch (DuplicateKeyException ex) {
				// a parallel rollup of the same day won the insert: update it
			}
		}
		return computed;
	}

	/** Rolls up {@code day} for every store that sent events that day; returns how many stores. */
	public int rollupAll(LocalDate day) {
		Date from = Date.from(day.atStartOfDay().toInstant(ZoneOffset.UTC));
		Date to = Date.from(day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
		List<String> stores = new ArrayList<>();
		for (Document row : events(List.of(new Document("$match", new Document("at", new Document("$gte", from)
				.append("$lt", to))), new Document("$group", new Document("_id", "$storeId"))))) {
			stores.add(row.getString("_id"));
		}
		stores.forEach(storeId -> rollupDay(storeId, day));
		return stores.size();
	}

	/** The daily job: yesterday is final once midnight has passed (and the day before, for late events). */
	@Scheduled(cron = "${analytics.rollup-cron:0 10 0 * * *}", zone = "UTC")
	public void nightly() {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		rollupAll(today.minusDays(1));
		rollupAll(today.minusDays(2));
	}

	// ------------------------------------------------------------------ reading a window

	/** One entry per day of {@code [start, end)}: stored rollups for past days, live numbers for today. */
	public List<AnalyticsDailyDocument> days(String storeId, Instant start, Instant end) {
		LocalDate first = start.atZone(ZoneOffset.UTC).toLocalDate();
		LocalDate last = end.minusMillis(1).atZone(ZoneOffset.UTC).toLocalDate();
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		Map<String, AnalyticsDailyDocument> stored = new HashMap<>();
		mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("date").gte(first.toString())
				.lte(last.toString())), AnalyticsDailyDocument.class).forEach(d -> stored.put(d.getDate(), d));
		boolean anyEvents = hasEvents(storeId, first, last);
		List<AnalyticsDailyDocument> out = new ArrayList<>();
		for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
			AnalyticsDailyDocument doc = stored.get(day.toString());
			if (day.isBefore(today) && doc == null && anyEvents) {
				doc = rollupDay(storeId, day);
			} else if (!day.isBefore(today)) {
				doc = anyEvents ? compute(storeId, day) : null;
			}
			out.add(doc == null ? AnalyticsDailyDocument.builder().storeId(storeId).date(day.toString()).build() : doc);
		}
		return out;
	}

	private boolean hasEvents(String storeId, LocalDate first, LocalDate last) {
		Date from = Date.from(first.atStartOfDay().toInstant(ZoneOffset.UTC));
		Date to = Date.from(last.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
		return mongo.exists(Query.query(Criteria.where("storeId").is(storeId).and("at").gte(from).lt(to)),
				AnalyticsEventDocument.class);
	}
}
