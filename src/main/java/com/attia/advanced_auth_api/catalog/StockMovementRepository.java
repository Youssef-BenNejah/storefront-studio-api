package com.attia.advanced_auth_api.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface StockMovementRepository extends MongoRepository<StockMovementDocument, String> {
	Page<StockMovementDocument> findByStoreIdAndProductId(String storeId, String productId, Pageable pageable);
}
