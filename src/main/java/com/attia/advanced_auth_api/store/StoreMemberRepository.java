package com.attia.advanced_auth_api.store;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface StoreMemberRepository extends MongoRepository<StoreMemberDocument, String> {
	Optional<StoreMemberDocument> findByStoreIdAndUserIdAndStatus(String storeId, String userId, String status);

	List<StoreMemberDocument> findByUserIdAndStatus(String userId, String status);
}
