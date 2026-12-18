package com.attia.advanced_auth_api.store;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface IdempotencyRepository extends MongoRepository<IdempotencyRecord, String> {
	Optional<IdempotencyRecord> findByUserIdAndKeyAndScope(String userId, String key, String scope);
}
