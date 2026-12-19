package com.attia.advanced_auth_api.analytics;

import com.attia.advanced_auth_api.analytics.EventService.Batch;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.storefront.StorefrontService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** T-60: {@code POST /events}. 204 whether or not the visitor allowed tracking. 120 requests a minute per IP. */
@RestController
@RequestMapping("/api/v1/public/stores/{storeKey}")
public class EventController {
	private final StorefrontService storefront;
	private final EventService events;

	public EventController(StorefrontService storefront, EventService events) {
		this.storefront = storefront;
		this.events = events;
	}

	@PostMapping("/events")
	public ResponseEntity<Void> events(@PathVariable String storeKey,
			@RequestHeader(name = "X-Store-Domain", required = false) String domain,
			@RequestHeader(name = "DNT", required = false) String dnt,
			@RequestHeader(name = "Sec-GPC", required = false) String gpc,
			@RequestHeader(name = "User-Agent", required = false) String userAgent, @RequestBody Batch batch,
			HttpServletRequest request) {
		StoreDocument store = storefront.resolve(storeKey, domain);
		events.ingest(store, batch, "1".equals(dnt == null ? null : dnt.trim()) || "1".equals(gpc == null ? null
				: gpc.trim()), userAgent);
		return ResponseEntity.noContent().build();
	}
}
