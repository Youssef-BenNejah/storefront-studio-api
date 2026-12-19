package com.attia.advanced_auth_api.export;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** I-06 {@code exports}: one ZIP build. The bytes live in media storage under {@link #storageKey}. */
@Document(collection = "exports")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExportDocument {
	public static final String QUEUED = "queued";
	public static final String RUNNING = "running";
	public static final String DONE = "done";
	public static final String FAILED = "failed";

	@Id
	private String id;
	private String storeId;
	private String jobId;
	private String state;
	private boolean includeAdmin;
	private boolean includeCredentials;
	private boolean includeOrders;
	private String fileName;
	private String storageKey;
	private long bytes;
	private boolean standalone;
	@Builder.Default
	private List<String> files = new ArrayList<>();
	private String error;
	private Instant expiresAt;
	private String createdBy;
	@CreatedDate
	private Instant createdAt;
}
