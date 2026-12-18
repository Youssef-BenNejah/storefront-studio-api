package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The single gate for store-scoped routes: resolves the store from the path id, checks the caller's membership
 * and minimum role, and answers 404 (never 403) to non-members so tenants cannot probe each other.
 */
@Service
public class StoreAccessService {
	private final StoreRepository stores;
	private final StoreMemberRepository members;

	public StoreAccessService(StoreRepository stores, StoreMemberRepository members) {
		this.stores = stores;
		this.members = members;
	}

	public record StoreAccess(StoreDocument store, StoreMemberDocument member) {
		public StoreRole role() {
			return member.getRole();
		}
	}

	public StoreAccess require(String storeId, String userId, StoreRole minimum) {
		if (storeId == null || !ObjectId.isValid(storeId)) {
			throw notFound();
		}
		StoreDocument store = stores.findById(storeId).orElseThrow(StoreAccessService::notFound);
		if (StoreDocument.DELETED.equals(store.getStatus())) {
			throw notFound();
		}
		StoreMemberDocument member = members
				.findByStoreIdAndUserIdAndStatus(storeId, userId, StoreMemberDocument.ACTIVE)
				.orElseThrow(StoreAccessService::notFound);
		if (!member.getRole().atLeast(minimum)) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
					"This action needs the " + minimum.name().toLowerCase() + " role");
		}
		if (StoreDocument.SUSPENDED.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.STORE_SUSPENDED, "This store is suspended");
		}
		return new StoreAccess(store, member);
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Store not found");
	}
}
