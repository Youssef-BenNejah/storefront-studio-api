package com.attia.advanced_auth_api.catalog;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface ProductRepository extends MongoRepository<ProductDocument, String> {
	long countByStoreIdAndDeletedAtIsNull(String storeId);
}
