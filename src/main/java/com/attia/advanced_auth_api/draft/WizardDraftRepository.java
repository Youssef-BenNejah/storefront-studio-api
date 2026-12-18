package com.attia.advanced_auth_api.draft;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface WizardDraftRepository extends MongoRepository<WizardDraftDocument, String> {
	Optional<WizardDraftDocument> findByUserId(String userId);

	void deleteByUserId(String userId);
}
