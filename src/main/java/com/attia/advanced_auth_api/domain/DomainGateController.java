package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Caddy's {@code on_demand_tls ask}: 200 when a certificate may be ordered for the host. Without it anybody could
 * point thousands of names at the server and use up its Let's Encrypt quota.
 */
@RestController
public class DomainGateController {
	private final StoreRepository stores;

	public DomainGateController(StoreRepository stores) {
		this.stores = stores;
	}

	@GetMapping("/api/v1/public/domains/allowed")
	public ResponseEntity<Void> allowed(@RequestParam String domain) {
		String host = domain.trim().toLowerCase(Locale.ROOT);
		String name = host.startsWith("www.") ? host.substring(4) : host;
		boolean known = stores.findByDomainKey(name).filter(DomainGateController::served).isPresent();
		return known ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
	}

	private static boolean served(StoreDocument store) {
		boolean open = StoreDocument.LIVE.equals(store.getStatus())
				|| StoreDocument.PROVISIONING.equals(store.getStatus());
		return open && store.getDomain() != null && !"platform-subdomain".equals(store.getDomain().getMode());
	}
}
