package com.attia.advanced_auth_api.repository;

import com.attia.advanced_auth_api.document.PasswordResetDocument;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface PasswordResetRepository extends MongoRepository<PasswordResetDocument, String> {
	Optional<PasswordResetDocument> findByTokenHash(String tokenHash);
	List<PasswordResetDocument> findByUserIdAndUsedAtIsNull(String userId);
}
