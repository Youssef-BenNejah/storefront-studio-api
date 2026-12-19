package com.attia.advanced_auth_api.provisioning;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 2.4 {@code jobs}: provisioning, DNS verification, SSL issuance and ZIP export. All state is here. */
@Document(collection = "jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobDocument {
	public static final String PROVISIONING = "provisioning";
	public static final String DNS_VERIFY = "dns-verify";
	public static final String SSL = "ssl";
	public static final String EXPORT = "export";

	public static final String QUEUED = "queued";
	public static final String RUNNING = "running";
	public static final String WAITING = "waiting";
	public static final String DONE = "done";
	public static final String FAILED = "failed";
	public static final String CANCELLED = "cancelled";

	public static final String STEP_PENDING = "pending";
	public static final String STEP_RUNNING = "running";
	public static final String STEP_DONE = "done";
	public static final String STEP_FAILED = "failed";

	@Id
	private String id;
	private String storeId;
	private String type;
	private String state;
	private String startedBy;
	@Builder.Default
	private List<Step> steps = new ArrayList<>();
	/** Free-form inputs of the job: {@code simulateDnsDelay}, {@code skipWait}, export options, {@code instant}. */
	@Builder.Default
	private Map<String, Object> options = new LinkedHashMap<>();
	@Builder.Default
	private Map<String, Object> result = new LinkedHashMap<>();
	private JobError error;
	private boolean delayNotice;
	/** Last used event sequence number (the SSE {@code id}). */
	private long eventSeq;
	/** While a worker runs the job it renews this; an expired lease means the worker died (restart safety). */
	private Instant leaseUntil;
	private int attempts;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
	private Instant finishedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Step {
		private String id;
		private String label;
		private String state = STEP_PENDING;
		private String detail;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class JobError {
		private String stepId;
		private String code;
		private String message;
	}

	public boolean isTerminal() {
		return DONE.equals(state) || FAILED.equals(state) || CANCELLED.equals(state);
	}

	public boolean flag(String key) {
		return Boolean.TRUE.equals(options.get(key));
	}
}
