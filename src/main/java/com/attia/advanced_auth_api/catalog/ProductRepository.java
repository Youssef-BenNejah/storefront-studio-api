package com.attia.advanced_auth_api.catalog;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ProductRepository extends MongoRepository<ProductDocument, String> {
	java.util.List<ProductDocument> findByStoreIdAndDeletedAtIsNull(String storeId);

	long countByStoreIdAndDeletedAtIsNull(String storeId);

	long countByStoreIdAndCategoryIdAndDeletedAtIsNull(String storeId, String categoryId);

	Optional<ProductDocument> findByStoreIdAndIdAndDeletedAtIsNull(String storeId, String id);

	Optional<ProductDocument> findByStoreIdAndSlugAndDeletedAtIsNull(String storeId, String slug);

	Optional<ProductDocument> findByStoreIdAndSkuAndDeletedAtIsNull(String storeId, String sku);
}
