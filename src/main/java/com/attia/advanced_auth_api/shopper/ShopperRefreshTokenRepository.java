package com.attia.advanced_auth_api.shopper;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ShopperRefreshTokenRepository extends MongoRepository<ShopperRefreshTokenDocument, String> {
	Optional<ShopperRefreshTokenDocument> findByTokenHash(String tokenHash);

	List<ShopperRefreshTokenDocument> findByShopperIdAndRevokedFalse(String shopperId);

	List<ShopperRefreshTokenDocument> findByShopperIdAndFamily(String shopperId, String family);
}
