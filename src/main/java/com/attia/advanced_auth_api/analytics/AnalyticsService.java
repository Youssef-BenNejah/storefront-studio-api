package com.attia.advanced_auth_api.analytics;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.order.OrderDocument;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * K-00 … K-11 (BACKEND-API.md section 5.K). Everything is computed from {@code orders} with aggregation
 * pipelines; days are UTC and series are zero-filled so a chart always has one point per day. Revenue is the sum
 * of {@code total} over orders that are not cancelled, the same figure the order desk shows.
 */
@Service
public class AnalyticsService {
	static final int MAX_DAYS = 366;
	private final MongoTemplate mongo;
	private final EventRollup rollup;

	public AnalyticsService(MongoTemplate mongo, EventRollup rollup) {
		this.mongo = mongo;
		this.rollup = rollup;
	}

	/** A half-open UTC window {@code [start, end)} and the window of the same length right before it. */
	public record Period(String range, Instant start, Instant end, Instant previousStart, int days) {
	}

	public record Kpis(BigDecimal revenue, long orders, BigDecimal aov, long visitors, double conversion) {
	}

	public record Deltas(Double revenue, Double orders, Double aov, Double visitors, Double conversion) {
	}

	/** {@code visitorsSimulated} stays in the payload for older clients; since phase 6 it is always false. */
	public record Overview(String range, Instant from, Instant to, Kpis kpis, Kpis prev, Deltas deltas,
			boolean visitorsSimulated, String currency) {
	}

	public record SeriesPoint(String date, BigDecimal revenue, long orders) {
	}

	public record TopProduct(String productId, String title, String image, long units, BigDecimal revenue) {
	}

	public record LowStock(String id, String title, String sku, int stock, String image) {
	}

	public record PendingOrder(String id, String number, String customerName, BigDecimal total, String currency,
			Instant placedAt) {
	}

	public record Dashboard(Overview overview, List<SeriesPoint> series, List<TopProduct> topProducts,
			List<LowStock> lowStock, List<PendingOrder> pending) {
	}

	// ------------------------------------------------------------------ period

	public Period period(String range, String from, String to) {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		if (from != null && !from.isBlank() && to != null && !to.isBlank()) {
			LocalDate start = parse("from", from);
			LocalDate end = parse("to", to);
			long days = ChronoUnit.DAYS.between(start, end) + 1;
			if (days < 1 || days > MAX_DAYS) {
				throw bad("from", "the window must be between 1 and " + MAX_DAYS + " days");
			}
			return window("custom", start, (int) days);
		}
		String r = range == null || range.isBlank() ? "30d" : range.toLowerCase(Locale.ROOT);
		int days = switch (r) {
			case "7d" -> 7;
			case "30d" -> 30;
			case "90d" -> 90;
			default -> throw bad("range", "must be 7d, 30d or 90d");
		};
		return window(r, today.minusDays(days - 1L), days);
	}

	private static Period window(String range, LocalDate first, int days) {
		Instant start = first.atStartOfDay().toInstant(ZoneOffset.UTC);
		Instant end = first.plusDays(days).atStartOfDay().toInstant(ZoneOffset.UTC);
		return new Period(range, start, end, start.minus(days, ChronoUnit.DAYS), days);
	}

	private static LocalDate parse(String field, String value) {
		try {
			return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
		} catch (RuntimeException ex) {
			throw bad(field, "must be a date such as 2026-03-01");
		}
	}

	private static ApiException bad(String field, String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, field + ": " + message,
				List.of(new FieldIssue(field, message)));
	}

	// ------------------------------------------------------------------ K-00

	public Dashboard dashboard(String storeId, String currency, Period p) {
		return new Dashboard(overview(storeId, currency, p), series(storeId, p), topProducts(storeId, p, 5, "revenue"),
				lowStock(storeId, 5), pending(storeId, 5));
	}

	// ------------------------------------------------------------------ K-01

	public Overview overview(String storeId, String currency, Period p) {
		Kpis current = kpis(storeId, p.start(), p.end(), p.days());
		Kpis previous = kpis(storeId, p.previousStart(), p.start(), p.days());
		Deltas deltas = new Deltas(delta(current.revenue().doubleValue(), previous.revenue().doubleValue()),
				delta(current.orders(), previous.orders()), delta(current.aov().doubleValue(),
						previous.aov().doubleValue()), delta(current.visitors(), previous.visitors()),
				delta(current.conversion(), previous.conversion()));
		return new Overview(p.range(), p.start(), p.end(), current, previous, deltas, false, currency);
	}

	private Kpis kpis(String storeId, Instant start, Instant end, int days) {
		List<Document> rows = run(List.of(match(storeId, start, end), new Document("$group",
				new Document("_id", null).append("revenue", new Document("$sum", "$total"))
						.append("orders", new Document("$sum", 1)))));
		BigDecimal revenue = BigDecimal.ZERO;
		long orders = 0;
		if (!rows.isEmpty()) {
			revenue = money(rows.get(0).get("revenue"));
			orders = ((Number) rows.get(0).get("orders")).longValue();
		}
		BigDecimal aov = orders == 0 ? BigDecimal.ZERO : revenue.divide(BigDecimal.valueOf(orders), 2,
				RoundingMode.HALF_UP);
		// Visitors come from the beacon rollups (T-60): distinct visitors per day, added up over the window.
		long visitors = uniqueVisitors(rollup.days(storeId, start, end));
		double conversion = visitors == 0 ? 0 : Math.min(100.0, round2(orders * 100.0 / visitors));
		return new Kpis(revenue, orders, aov, visitors, conversion);
	}

	/** Percent change against the previous period; {@code null} when there is nothing to compare with. */
	static Double delta(double current, double previous) {
		if (previous == 0) {
			return null;
		}
		return round2((current - previous) / previous * 100);
	}

	// ------------------------------------------------------------------ K-02 / K-03

	/** One point per day of the window, {@code 0} for days without orders. */
	public List<SeriesPoint> series(String storeId, Period p) {
		List<Document> rows = run(List.of(match(storeId, p.start(), p.end()),
				new Document("$group", new Document("_id", new Document("$dateTrunc",
						new Document("date", "$placedAt").append("unit", "day").append("timezone", "UTC")))
						.append("revenue", new Document("$sum", "$total"))
						.append("orders", new Document("$sum", 1)))));
		Map<LocalDate, Document> byDay = new HashMap<>();
		for (Document row : rows) {
			Date day = row.getDate("_id");
			byDay.put(day.toInstant().atZone(ZoneOffset.UTC).toLocalDate(), row);
		}
		List<SeriesPoint> out = new ArrayList<>();
		LocalDate day = p.start().atZone(ZoneOffset.UTC).toLocalDate();
		for (int i = 0; i < p.days(); i++, day = day.plusDays(1)) {
			Document row = byDay.get(day);
			out.add(row == null ? new SeriesPoint(day.toString(), BigDecimal.ZERO.setScale(2), 0)
					: new SeriesPoint(day.toString(), money(row.get("revenue")),
							((Number) row.get("orders")).longValue()));
		}
		return out;
	}

	// ------------------------------------------------------------------ K-04 … K-06

	public List<TopProduct> topProducts(String storeId, Period p, int limit, String by) {
		String sortField = "units".equals(by) ? "units" : "revenue";
		List<Document> rows = run(List.of(match(storeId, p.start(), p.end()), new Document("$unwind", "$lines"),
				new Document("$group", new Document("_id", "$lines.productId")
						.append("title", new Document("$first", "$lines.title"))
						.append("image", new Document("$first", "$lines.image"))
						.append("units", new Document("$sum", "$lines.quantity"))
						.append("revenue", new Document("$sum", new Document("$multiply",
								List.of("$lines.price", "$lines.quantity"))))),
				new Document("$sort", new Document(sortField, -1).append("_id", 1)),
				new Document("$limit", Math.max(1, Math.min(limit, 50)))));
		return rows.stream().map(r -> new TopProduct(String.valueOf(r.get("_id")), r.getString("title"),
				r.getString("image"), ((Number) r.get("units")).longValue(), money(r.get("revenue")))).toList();
	}

	public List<LowStock> lowStock(String storeId, int threshold) {
		Query query = Query.query(Criteria.where("storeId").is(storeId).and("deletedAt").is(null)
				.and("status").ne("draft").and("stock").lte(Math.max(0, threshold)))
				.with(Sort.by("stock", "title")).limit(50);
		return mongo.find(query, ProductDocument.class).stream().map(pr -> new LowStock(pr.getId(), pr.getTitle(),
				pr.getSku(), pr.getStock(), firstImage(pr))).toList();
	}

	private static String firstImage(ProductDocument pr) {
		return pr.getImages() == null || pr.getImages().isEmpty() ? null : pr.getImages().get(0).getUrl();
	}

	public List<PendingOrder> pending(String storeId, int limit) {
		Query query = Query.query(Criteria.where("storeId").is(storeId).and("status").is(OrderDocument.PENDING))
				.with(Sort.by(Sort.Direction.DESC, "placedAt")).limit(Math.max(1, Math.min(limit, 50)));
		return mongo.find(query, OrderDocument.class).stream().map(o -> new PendingOrder(o.getId(), o.getNumber(),
				o.getCustomerName(), o.getTotal(), o.getCurrency(), o.getPlacedAt())).toList();
	}

	// ------------------------------------------------------------------ K-07 … K-10 (derived)

	/** K-07: real numbers from the beacon; a store that has not sent events yet simply shows zeros. */
	public Map<String, Object> traffic(String storeId, Period p) {
		List<AnalyticsDailyDocument> days = rollup.days(storeId, p.start(), p.end());
		long visitors = uniqueVisitors(days);
		long sessions = days.stream().mapToLong(AnalyticsDailyDocument::getSessions).sum();
		Map<String, Long> pages = new LinkedHashMap<>();
		Map<String, Long> referrers = new LinkedHashMap<>();
		Map<String, Long> devices = new LinkedHashMap<>();
		for (AnalyticsDailyDocument d : days) {
			d.getTopPages().forEach(x -> pages.merge(x.getPath(), x.getViews(), Long::sum));
			d.getTopReferrers().forEach(x -> referrers.merge(x.getReferrer(), x.getVisits(), Long::sum));
			d.getDevices().forEach((k, v) -> devices.merge(k, v, Long::sum));
		}
		long deviceTotal = devices.values().stream().mapToLong(Long::longValue).sum();
		Map<String, Object> deviceShare = new LinkedHashMap<>();
		for (String key : List.of("mobile", "desktop", "tablet")) {
			deviceShare.put(key, deviceTotal == 0 ? 0 : Math.round(devices.getOrDefault(key, 0L) * 100.0
					/ deviceTotal));
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("simulated", false);
		out.put("visitors", visitors);
		out.put("sessions", sessions);
		out.put("topPages", top(pages, "path", "views"));
		out.put("topReferrers", top(referrers, "referrer", "visits"));
		out.put("devices", deviceShare);
		return out;
	}

	private static List<Map<String, Object>> top(Map<String, Long> counts, String key, String value) {
		return counts.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()
				.thenComparing(Map.Entry.comparingByKey())).limit(10).map(e -> {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put(key, e.getKey());
					row.put(value, e.getValue());
					return row;
				}).toList();
	}

	/**
	 * A visitor who came on three days of the range counts once. Days whose key list was capped add the keys they could not
	 * store as a surplus (so the number is never below the truth by more than that, and never double counts stored keys).
	 */
	public static long uniqueVisitors(List<AnalyticsDailyDocument> days) {
		return union(days, AnalyticsDailyDocument::getVisitorKeys, AnalyticsDailyDocument::getVisitors);
	}

	public static long uniqueStep(List<AnalyticsDailyDocument> days, String type,
			java.util.function.ToLongFunction<AnalyticsDailyDocument> exact) {
		return union(days, d -> d.getStepKeys() == null ? null : d.getStepKeys().get(type), exact);
	}

	private static long union(List<AnalyticsDailyDocument> days,
			java.util.function.Function<AnalyticsDailyDocument, List<String>> keys,
			java.util.function.ToLongFunction<AnalyticsDailyDocument> exact) {
		java.util.Set<String> seen = new java.util.HashSet<>();
		long surplus = 0;
		for (AnalyticsDailyDocument d : days) {
			List<String> k = keys.apply(d);
			long n = exact.applyAsLong(d);
			if (k == null || k.isEmpty()) {
				surplus += n; // a rollup from before the keys existed: its number is all there is
			} else {
				seen.addAll(k);
				surplus += Math.max(0, n - k.size());
			}
		}
		return seen.size() + surplus;
	}

	/** K-08: distinct visitors that reached each step (the purchase step is the beacon's, orders are K-00). */
	public Map<String, Object> funnel(String storeId, Period p) {
		List<AnalyticsDailyDocument> days = rollup.days(storeId, p.start(), p.end());
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("simulated", false);
		out.put("steps", List.of(Map.of("step", "visits", "count", uniqueVisitors(days)),
				Map.of("step", "productViews", "count", uniqueStep(days, "product_view",
						AnalyticsDailyDocument::getProductViewers)),
				Map.of("step", "addToCart", "count", uniqueStep(days, "add_to_cart",
						AnalyticsDailyDocument::getCartAdders)),
				Map.of("step", "checkout", "count", uniqueStep(days, "begin_checkout",
						AnalyticsDailyDocument::getCheckoutStarters)),
				Map.of("step", "purchase", "count", uniqueStep(days, "purchase",
						AnalyticsDailyDocument::getPurchasers))));
		return out;
	}

	public List<Map<String, Object>> salesByCategory(String storeId, Period p) {
		List<Document> rows = run(List.of(match(storeId, p.start(), p.end()), new Document("$unwind", "$lines"),
				new Document("$group", new Document("_id", "$lines.productId")
						.append("units", new Document("$sum", "$lines.quantity"))
						.append("revenue", new Document("$sum", new Document("$multiply",
								List.of("$lines.price", "$lines.quantity")))))));
		Map<String, String> categoryOf = new HashMap<>();
		mongo.find(Query.query(Criteria.where("storeId").is(storeId)), ProductDocument.class)
				.forEach(pr -> categoryOf.put(pr.getId(), pr.getCategoryId()));
		Map<String, BigDecimal> revenue = new LinkedHashMap<>();
		Map<String, Long> units = new HashMap<>();
		for (Document r : rows) {
			String category = categoryOf.getOrDefault(String.valueOf(r.get("_id")), "uncategorised");
			revenue.merge(category, money(r.get("revenue")), BigDecimal::add);
			units.merge(category, ((Number) r.get("units")).longValue(), Long::sum);
		}
		return revenue.entrySet().stream().sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
				.map(e -> Map.<String, Object>of("categoryId", e.getKey(), "revenue", e.getValue(), "units",
						units.get(e.getKey()))).toList();
	}

	public Map<String, Object> customers(String storeId, Period p) {
		Criteria inRange = Criteria.where("storeId").is(storeId).and("createdAt").gte(p.start()).lt(p.end());
		long fresh = mongo.count(Query.query(inRange), CustomerDocument.class);
		List<Document> buyers = run(List.of(match(storeId, p.start(), p.end()),
				new Document("$group", new Document("_id", "$customerId"))));
		Set<String> buyerIds = buyers.stream().map(d -> String.valueOf(d.get("_id"))).collect(Collectors.toSet());
		long returning = mongo.find(Query.query(Criteria.where("storeId").is(storeId)
				.and("createdAt").lt(p.start())), CustomerDocument.class).stream()
				.filter(c -> buyerIds.contains(c.getId())).count();
		List<CustomerDocument> spenders = mongo.find(Query.query(Criteria.where("storeId").is(storeId)
				.and("ordersCount").gt(0)), CustomerDocument.class);
		BigDecimal total = spenders.stream().map(CustomerDocument::getTotalSpent).reduce(BigDecimal.ZERO,
				BigDecimal::add);
		BigDecimal ltv = spenders.isEmpty() ? BigDecimal.ZERO : total.divide(BigDecimal.valueOf(spenders.size()), 2,
				RoundingMode.HALF_UP);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("newCustomers", fresh);
		out.put("returningCustomers", returning);
		out.put("averageLifetimeValue", ltv);
		return out;
	}

	// ------------------------------------------------------------------ K-11

	public byte[] exportCsv(String storeId, String report, Period p) {
		StringBuilder csv = new StringBuilder();
		switch (report == null ? "" : report) {
			case "orders" -> {
				csv.append("number,placedAt,customer,email,status,paymentStatus,total,currency\n");
				mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("placedAt").gte(p.start())
						.lt(p.end())).with(Sort.by(Sort.Direction.DESC, "placedAt")), OrderDocument.class)
						.forEach(o -> row(csv, o.getNumber(), o.getPlacedAt(), o.getCustomerName(), o.getEmail(),
								o.getStatus(), o.getPaymentStatus(), o.getTotal(), o.getCurrency()));
			}
			case "products" -> {
				csv.append("title,sku,price,stock,units,revenue\n");
				Map<String, TopProduct> sold = topProducts(storeId, p, 50, "revenue").stream()
						.collect(Collectors.toMap(TopProduct::productId, t -> t, (a, b) -> a));
				mongo.find(Query.query(Criteria.where("storeId").is(storeId).and("deletedAt").is(null)),
						ProductDocument.class).forEach(pr -> {
							TopProduct t = sold.get(pr.getId());
							row(csv, pr.getTitle(), pr.getSku(), pr.getPrice(), pr.getStock(),
									t == null ? 0 : t.units(), t == null ? BigDecimal.ZERO : t.revenue());
						});
			}
			case "customers" -> {
				csv.append("name,email,orders,totalSpent,lastOrderAt\n");
				mongo.find(Query.query(Criteria.where("storeId").is(storeId)).with(Sort.by(Sort.Direction.DESC,
						"totalSpent")), CustomerDocument.class).forEach(c -> row(csv, c.getName(), c.getEmail(),
								c.getOrdersCount(), c.getTotalSpent(), c.getLastOrderAt()));
			}
			default -> throw bad("report", "must be orders, products or customers");
		}
		return csv.toString().getBytes(StandardCharsets.UTF_8);
	}

	/** RFC 4180 quoting plus a leading quote on cells a spreadsheet could read as a formula. */
	private static void row(StringBuilder csv, Object... cells) {
		for (int i = 0; i < cells.length; i++) {
			String text = cells[i] == null ? "" : String.valueOf(cells[i]);
			if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 && !text.matches("-?\\d+(\\.\\d+)?")) {
				text = "'" + text;
			}
			csv.append(i == 0 ? "" : ",").append('"').append(text.replace("\"", "\"\"")).append('"');
		}
		csv.append('\n');
	}

	// ------------------------------------------------------------------ helpers

	private static Document match(String storeId, Instant start, Instant end) {
		return new Document("$match", new Document("storeId", storeId).append("status",
				new Document("$ne", OrderDocument.CANCELLED)).append("placedAt",
						new Document("$gte", Date.from(start)).append("$lt", Date.from(end))));
	}

	private List<Document> run(List<Document> pipeline) {
		return mongo.getCollection("orders").aggregate(pipeline).into(new ArrayList<>());
	}

	private static BigDecimal money(Object value) {
		BigDecimal out;
		if (value instanceof Decimal128 d) {
			out = d.bigDecimalValue();
		} else if (value instanceof Number n) {
			out = new BigDecimal(n.toString());
		} else {
			out = BigDecimal.ZERO;
		}
		return out.setScale(2, RoundingMode.HALF_UP);
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}
}
