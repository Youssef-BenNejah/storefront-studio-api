package com.attia.advanced_auth_api.shopper;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopperRepository extends MongoRepository<ShopperDocument, String> {
	Optional<ShopperDocument> findByStoreIdAndEmail(String storeId, String email);

	Optional<ShopperDocument> findByStoreIdAndId(String storeId, String id);

	boolean existsByStoreIdAndEmail(String storeId, String email);
}
