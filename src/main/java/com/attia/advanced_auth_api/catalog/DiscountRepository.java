package com.attia.advanced_auth_api.catalog;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface DiscountRepository extends MongoRepository<DiscountDocument, String> {
	Optional<DiscountDocument> findByStoreIdAndId(String storeId, String id);

	Optional<DiscountDocument> findByStoreIdAndCode(String storeId, String code);
}
