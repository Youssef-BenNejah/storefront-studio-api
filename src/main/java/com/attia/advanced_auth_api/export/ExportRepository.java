package com.attia.advanced_auth_api.export;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ExportRepository extends MongoRepository<ExportDocument, String> {
	Optional<ExportDocument> findByIdAndStoreId(String id, String storeId);

	List<ExportDocument> findByExpiresAtBefore(Instant instant);
}
