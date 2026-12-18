package com.attia.advanced_auth_api.customer;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CustomerRepository extends MongoRepository<CustomerDocument, String> {
	Optional<CustomerDocument> findByStoreIdAndIdAndAnonymisedAtIsNull(String storeId, String id);

	Optional<CustomerDocument> findByStoreIdAndEmail(String storeId, String email);
}
