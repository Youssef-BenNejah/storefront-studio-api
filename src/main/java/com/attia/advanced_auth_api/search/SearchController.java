package com.attia.advanced_auth_api.search;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.search.SearchService.Results;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** S-05. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/search")
public class SearchController {
	private final SearchService search;
	private final StoreAccessService access;

	public SearchController(SearchService search, StoreAccessService access) {
		this.search = search;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<Results>> search(@PathVariable String storeId,
			@RequestParam(name = "q", defaultValue = "") String q,
			@RequestParam(name = "types", required = false) String types,
			@RequestParam(name = "limit", defaultValue = "5") int limit, Authentication authentication) {
		StoreDocument store = access.require(storeId,
				((AuthenticatedUser) authentication.getPrincipal()).getId(), StoreRole.SUPPORT).store();
		Set<String> wanted = new HashSet<>();
		if (types != null && !types.isBlank()) {
			Arrays.stream(types.split(",")).map(String::trim).filter(SearchService.TYPES::contains)
					.forEach(wanted::add);
		}
		return ResponseEntity.ok(ApiResponse.success("OK", search.search(store, q, wanted, limit)));
	}
}
