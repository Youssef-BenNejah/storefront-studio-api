package com.attia.advanced_auth_api.analytics;

import com.attia.advanced_auth_api.analytics.AnalyticsService.Dashboard;
import com.attia.advanced_auth_api.analytics.AnalyticsService.LowStock;
import com.attia.advanced_auth_api.analytics.AnalyticsService.Overview;
import com.attia.advanced_auth_api.analytics.AnalyticsService.Period;
import com.attia.advanced_auth_api.analytics.AnalyticsService.PendingOrder;
import com.attia.advanced_auth_api.analytics.AnalyticsService.SeriesPoint;
import com.attia.advanced_auth_api.analytics.AnalyticsService.TopProduct;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** K-00 … K-11 (BACKEND-API.md section 5.K). Read access for every role, the CSV export needs MANAGER. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}")
public class AnalyticsController {
	private final AnalyticsService analytics;
	private final StoreAccessService access;

	public AnalyticsController(AnalyticsService analytics, StoreAccessService access) {
		this.analytics = analytics;
		this.access = access;
	}

	private StoreDocument store(String storeId, Authentication authentication, StoreRole role) {
		return access.require(storeId, ((AuthenticatedUser) authentication.getPrincipal()).getId(), role).store();
	}

	@GetMapping("/dashboard")
	public ResponseEntity<ApiResponse<Dashboard>> dashboard(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, Authentication authentication) {
		StoreDocument store = store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.dashboard(storeId,
				store.getIdentity().getCurrency(), analytics.period(range, from, to))));
	}

	@GetMapping("/analytics/overview")
	public ResponseEntity<ApiResponse<Overview>> overview(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, Authentication authentication) {
		StoreDocument store = store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.overview(storeId,
				store.getIdentity().getCurrency(), analytics.period(range, from, to))));
	}

	@GetMapping("/analytics/revenue-series")
	public ResponseEntity<ApiResponse<List<SeriesPoint>>> revenue(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.series(storeId,
				analytics.period(range, from, to))));
	}

	/** Same points as K-02; the frontend reads {@code orders} from them. */
	@GetMapping("/analytics/orders-series")
	public ResponseEntity<ApiResponse<List<SeriesPoint>>> orders(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, Authentication authentication) {
		return revenue(storeId, range, from, to, authentication);
	}

	@GetMapping("/analytics/top-products")
	public ResponseEntity<ApiResponse<List<TopProduct>>> top(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to,
			@RequestParam(name = "limit", defaultValue = "5") int limit,
			@RequestParam(name = "by", defaultValue = "revenue") String by, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.topProducts(storeId,
				analytics.period(range, from, to), limit, by)));
	}

	@GetMapping("/analytics/low-stock")
	public ResponseEntity<ApiResponse<List<LowStock>>> lowStock(@PathVariable String storeId,
			@RequestParam(name = "threshold", defaultValue = "5") int threshold, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.lowStock(storeId, threshold)));
	}

	@GetMapping("/analytics/pending-orders")
	public ResponseEntity<ApiResponse<List<PendingOrder>>> pending(@PathVariable String storeId,
			@RequestParam(name = "limit", defaultValue = "5") int limit, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.pending(storeId, limit)));
	}

	@GetMapping("/analytics/traffic")
	public ResponseEntity<ApiResponse<Map<String, Object>>> traffic(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.traffic(storeId,
				analytics.period(range, null, null))));
	}

	@GetMapping("/analytics/conversion-funnel")
	public ResponseEntity<ApiResponse<Map<String, Object>>> funnel(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.funnel(storeId,
				analytics.period(range, null, null))));
	}

	@GetMapping("/analytics/sales-by-category")
	public ResponseEntity<ApiResponse<List<Map<String, Object>>>> byCategory(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.salesByCategory(storeId,
				analytics.period(range, null, null))));
	}

	@GetMapping("/analytics/customers")
	public ResponseEntity<ApiResponse<Map<String, Object>>> customers(@PathVariable String storeId,
			@RequestParam(name = "range", required = false) String range, Authentication authentication) {
		store(storeId, authentication, StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", analytics.customers(storeId,
				analytics.period(range, null, null))));
	}

	@GetMapping("/analytics/export")
	public ResponseEntity<byte[]> export(@PathVariable String storeId, @RequestParam("report") String report,
			@RequestParam(name = "range", required = false) String range,
			@RequestParam(name = "from", required = false) String from,
			@RequestParam(name = "to", required = false) String to, Authentication authentication) {
		store(storeId, authentication, StoreRole.MANAGER);
		byte[] csv = analytics.exportCsv(storeId, report, analytics.period(range, from, to));
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + report + ".csv\"").body(csv);
	}
}
