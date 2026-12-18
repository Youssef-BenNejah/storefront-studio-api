package com.attia.advanced_auth_api.config;

import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.EmailVerificationDocument;
import com.attia.advanced_auth_api.document.PasswordResetDocument;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MongoIndexInitializer {
	private final MongoTemplate mongoTemplate;

	@EventListener(ApplicationReadyEvent.class)
	public void createIndexes() {
		IndexOperations userIndexes = mongoTemplate.indexOps(UserDocument.class);
		userIndexes.createIndex(new Index().on("email", Sort.Direction.ASC).unique().named("users_email_unique"));

		IndexOperations refreshIndexes = mongoTemplate.indexOps(RefreshTokenDocument.class);
		refreshIndexes.createIndex(new Index().on("tokenHash", Sort.Direction.ASC).unique().named("refresh_token_hash_unique"));
		refreshIndexes.createIndex(new Index().on("expiresAt", Sort.Direction.ASC)
				.expire(0L, TimeUnit.SECONDS).named("refresh_token_expires_ttl"));
		refreshIndexes.createIndex(new Index().on("userId", Sort.Direction.ASC).on("revoked", Sort.Direction.ASC)
				.named("refresh_token_user_revoked"));

		refreshIndexes.createIndex(new Index().on("userId", Sort.Direction.ASC).on("family", Sort.Direction.ASC)
				.named("refresh_token_user_family"));

		IndexOperations resetIndexes = mongoTemplate.indexOps(PasswordResetDocument.class);
		resetIndexes.createIndex(new Index().on("tokenHash", Sort.Direction.ASC).unique().named("password_reset_hash_unique"));
		resetIndexes.createIndex(new Index().on("expiresAt", Sort.Direction.ASC)
				.expire(0L, TimeUnit.SECONDS).named("password_reset_expires_ttl"));
		resetIndexes.createIndex(new Index().on("userId", Sort.Direction.ASC).named("password_reset_user"));

		IndexOperations verifyIndexes = mongoTemplate.indexOps(EmailVerificationDocument.class);
		verifyIndexes.createIndex(new Index().on("tokenHash", Sort.Direction.ASC).unique().named("email_verification_hash_unique"));
		verifyIndexes.createIndex(new Index().on("expiresAt", Sort.Direction.ASC)
				.expire(0L, TimeUnit.SECONDS).named("email_verification_expires_ttl"));
		verifyIndexes.createIndex(new Index().on("userId", Sort.Direction.ASC).named("email_verification_user"));

		IndexOperations auditIndexes = mongoTemplate.indexOps(AuditLogDocument.class);
		auditIndexes.createIndex(new Index().on("createdAt", Sort.Direction.ASC)
				.expire(7776000L, TimeUnit.SECONDS).named("audit_logs_ttl"));
		auditIndexes.createIndex(new Index().on("userId", Sort.Direction.ASC).on("createdAt", Sort.Direction.ASC)
				.named("audit_logs_user_created"));
	}
}
