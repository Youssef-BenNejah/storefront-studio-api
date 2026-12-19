package com.attia.advanced_auth_api.provisioning;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface JobEventRepository extends MongoRepository<JobEventDocument, String> {
	List<JobEventDocument> findByJobIdAndSeqGreaterThanOrderBySeqAsc(String jobId, long seq);

	List<JobEventDocument> findByJobIdAndNameOrderBySeqDesc(String jobId, String name, Pageable pageable);

	void deleteByJobId(String jobId);
}
