package com.attia.advanced_auth_api.draft;

import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface WizardDraftSnapshotRepository extends MongoRepository<WizardDraftSnapshot, String> {
	List<WizardDraftSnapshot> findByUserIdOrderBySavedAtDesc(String userId);

	Optional<WizardDraftSnapshot> findByIdAndUserId(String id, String userId);

	void deleteByUserId(String userId);
}
