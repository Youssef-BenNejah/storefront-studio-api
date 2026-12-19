package com.attia.advanced_auth_api.document;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "audit_logs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditLogDocument {
	@Id
	private String id;
	private String userId;
	private String storeId;
	private String targetId;
	/** {@code USER} (default, the platform accounts), {@code SHOPPER} or {@code SYSTEM}. */
	private String actorType;
	private String targetType;
	/** Free-form detail of the action (never secrets or personal data beyond ids). */
	private java.util.Map<String, Object> meta;
	private AuditAction action;
	private String ipAddress;
	private String userAgent;
	@CreatedDate
	private Instant createdAt;
}
