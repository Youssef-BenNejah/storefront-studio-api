package com.attia.advanced_auth_api.media;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface MediaAssetRepository extends MongoRepository<MediaAssetDocument, String> {
	Optional<MediaAssetDocument> findByStoreIdAndId(String storeId, String id);
}
