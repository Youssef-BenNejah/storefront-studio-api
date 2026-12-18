package com.attia.advanced_auth_api.catalog;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CategoryRepository extends MongoRepository<CategoryDocument, String> {
	long countByStoreId(String storeId);

	List<CategoryDocument> findByStoreIdOrderByPositionAsc(String storeId);

	Optional<CategoryDocument> findByStoreIdAndId(String storeId, String id);

	Optional<CategoryDocument> findByStoreIdAndSlug(String storeId, String slug);
}
