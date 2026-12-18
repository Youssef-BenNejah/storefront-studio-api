package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.dto.StoreMembershipResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Feeds {@code stores[]} of {@code GET /auth/me} (A-05): the live stores a user belongs to. */
@Service
public class StoreMembershipLookup {
	private final StoreMemberRepository members;
	private final StoreRepository stores;

	public StoreMembershipLookup(StoreMemberRepository members, StoreRepository stores) {
		this.members = members;
		this.stores = stores;
	}

	public List<StoreMembershipResponse> membershipsFor(String userId) {
		List<StoreMemberDocument> memberships = members.findByUserIdAndStatus(userId, StoreMemberDocument.ACTIVE);
		if (memberships.isEmpty()) {
			return new ArrayList<>();
		}
		Map<String, StoreDocument> byId = stores.findAllById(
				memberships.stream().map(StoreMemberDocument::getStoreId).toList()).stream()
				.filter(s -> !StoreDocument.DELETED.equals(s.getStatus()))
				.collect(Collectors.toMap(StoreDocument::getId, Function.identity()));
		return memberships.stream()
				.filter(m -> byId.containsKey(m.getStoreId()))
				.sorted((a, b) -> byId.get(b.getStoreId()).getCreatedAt().compareTo(byId.get(a.getStoreId())
						.getCreatedAt()))
				.map(m -> StoreMembershipResponse.builder()
						.storeId(m.getStoreId())
						.name(byId.get(m.getStoreId()).getIdentity().getName())
						.role(m.getRole().name())
						.build())
				.collect(Collectors.toCollection(ArrayList::new));
	}
}
