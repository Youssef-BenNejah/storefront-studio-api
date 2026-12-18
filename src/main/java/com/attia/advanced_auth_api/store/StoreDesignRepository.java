package com.attia.advanced_auth_api.store;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface StoreDesignRepository extends MongoRepository<StoreDesignDocument, String> {
	Optional<StoreDesignDocument> findByStoreIdAndVersion(String storeId, int version);

	List<StoreDesignDocument> findByStoreIdInAndState(List<String> storeIds, String state);
}
