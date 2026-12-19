package com.attia.advanced_auth_api.provisioning;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One persisted SSE event of a job; {@code seq} is the SSE id, so a client can resume with Last-Event-ID. */
@Document(collection = "job_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobEventDocument {
	@Id
	private String id;
	private String jobId;
	private long seq;
	private String name;
	/** The JSON payload, already serialised. */
	private String data;
	private Instant at;
}
