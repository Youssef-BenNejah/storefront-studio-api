package com.attia.advanced_auth_api.repository;

import com.attia.advanced_auth_api.document.EmailVerificationDocument;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface EmailVerificationRepository extends MongoRepository<EmailVerificationDocument, String> {
	Optional<EmailVerificationDocument> findByTokenHash(String tokenHash);
	List<EmailVerificationDocument> findByUserIdAndUsedAtIsNull(String userId);
}
