package com.attia.advanced_auth_api.service;

import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.repository.AuditLogRepository;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
	private final AuditLogRepository repository;

	public AuditService(AuditLogRepository repository) {
		this.repository = repository;
	}

	@Async("auditTaskExecutor")
	public void log(String userId, AuditAction action, String ipAddress, String userAgent) {
		AuditLogDocument doc = AuditLogDocument.builder()
				.userId(userId)
				.action(action)
				.ipAddress(ipAddress)
				.userAgent(userAgent)
				.build();
		repository.save(doc);
	}

	/** Store-scoped audit entry (BACKEND-API.md 12.3): {@code storeId} and the changed resource id are recorded. */
	@Async("auditTaskExecutor")
	public void logStore(String userId, String storeId, String targetId, AuditAction action, String ipAddress,
			String userAgent) {
		repository.save(AuditLogDocument.builder()
				.userId(userId)
				.storeId(storeId)
				.targetId(targetId)
				.action(action)
				.ipAddress(ipAddress)
				.userAgent(userAgent)
				.build());
	}

	/** Full-detail entry: who (user, shopper or system), what, on which target and in which store. */
	@Async("auditTaskExecutor")
	public void logEvent(String actorType, String actorId, String storeId, AuditAction action, String targetType,
			String targetId, java.util.Map<String, Object> meta, String ipAddress, String userAgent) {
		repository.save(AuditLogDocument.builder()
				.actorType(actorType)
				.userId(actorId)
				.storeId(storeId)
				.targetType(targetType)
				.targetId(targetId)
				.meta(meta == null || meta.isEmpty() ? null : new java.util.LinkedHashMap<>(meta))
				.action(action)
				.ipAddress(ipAddress)
				.userAgent(userAgent)
				.build());
	}

	/** Same as {@link #logEvent} but written before the call returns, for actions that must never go unrecorded. */
	public void recordNow(String actorType, String actorId, String storeId, AuditAction action, String targetType,
			String targetId, java.util.Map<String, Object> meta, String ipAddress, String userAgent) {
		repository.save(AuditLogDocument.builder()
				.actorType(actorType)
				.userId(actorId)
				.storeId(storeId)
				.targetType(targetType)
				.targetId(targetId)
				.meta(meta == null || meta.isEmpty() ? null : new java.util.LinkedHashMap<>(meta))
				.action(action)
				.ipAddress(ipAddress)
				.userAgent(userAgent)
				.build());
	}
}
