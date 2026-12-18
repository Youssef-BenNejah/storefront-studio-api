package com.attia.advanced_auth_api.catalog;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface DiscountRepository extends MongoRepository<DiscountDocument, String> {
}
