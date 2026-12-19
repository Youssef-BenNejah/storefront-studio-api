package com.attia.advanced_auth_api.order;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface OrderRepository extends MongoRepository<OrderDocument, String> {
	Optional<OrderDocument> findByStoreIdAndId(String storeId, String id);

	Optional<OrderDocument> findByStoreIdAndNumber(String storeId, String number);
}
