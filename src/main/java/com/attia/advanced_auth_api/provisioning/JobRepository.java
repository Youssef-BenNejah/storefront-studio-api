package com.attia.advanced_auth_api.provisioning;

import java.time.Instant;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface JobRepository extends MongoRepository<JobDocument, String> {
	List<JobDocument> findByStateInAndLeaseUntilBefore(List<String> states, Instant before);

	List<JobDocument> findByStateIn(List<String> states);
}
