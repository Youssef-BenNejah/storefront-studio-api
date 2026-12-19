package com.attia.advanced_auth_api.store;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface StoreRepository extends MongoRepository<StoreDocument, String> {
	boolean existsBySlug(String slug);

	boolean existsByDomainKey(String domainKey);

	Optional<StoreDocument> findBySlug(String slug);

	Optional<StoreDocument> findByDomainKey(String domainKey);
}
