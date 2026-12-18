package com.attia.advanced_auth_api.catalog;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface CategoryRepository extends MongoRepository<CategoryDocument, String> {
	long countByStoreId(String storeId);
}
