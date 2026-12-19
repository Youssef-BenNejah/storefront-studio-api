package com.attia.advanced_auth_api.shopper;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopperResetRepository extends MongoRepository<ShopperResetDocument, String> {
	Optional<ShopperResetDocument> findByTokenHash(String tokenHash);

	List<ShopperResetDocument> findByShopperIdAndUsedAtIsNull(String shopperId);
}
