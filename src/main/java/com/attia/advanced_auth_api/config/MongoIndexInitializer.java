package com.attia.advanced_auth_api.config;

import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.DiscountDocument;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.StockMovementDocument;
import com.attia.advanced_auth_api.customer.CustomerDocument;
import com.attia.advanced_auth_api.document.AuditLogDocument;
import com.attia.advanced_auth_api.document.EmailVerificationDocument;
import com.attia.advanced_auth_api.document.PasswordResetDocument;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.draft.WizardDraftDocument;
import com.attia.advanced_auth_api.media.MediaAssetDocument;
import com.attia.advanced_auth_api.store.IdempotencyRecord;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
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
		auditIndexes.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
				.sparse().named("audit_logs_store_created"));

		createStoreIndexes();
	}

	/** BACKEND-API.md section 10: stores, membership, designs, catalog, drafts and idempotency keys. */
	private void createStoreIndexes() {
		IndexOperations stores = mongoTemplate.indexOps(StoreDocument.class);
		stores.createIndex(new Index().on("slug", Sort.Direction.ASC).unique().named("stores_slug_unique"));
		stores.createIndex(new Index().on("domainKey", Sort.Direction.ASC).unique().sparse()
				.named("stores_domain_key_unique"));
		stores.createIndex(new Index().on("ownerId", Sort.Direction.ASC).on("status", Sort.Direction.ASC)
				.named("stores_owner_status"));

		IndexOperations members = mongoTemplate.indexOps(StoreMemberDocument.class);
		members.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("userId", Sort.Direction.ASC).unique()
				.named("store_members_store_user_unique"));
		members.createIndex(new Index().on("userId", Sort.Direction.ASC).named("store_members_user"));

		IndexOperations storeDesigns = mongoTemplate.indexOps(StoreDesignDocument.class);
		storeDesigns.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("version", Sort.Direction.DESC)
				.unique().named("store_designs_store_version_unique"));
		storeDesigns.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("state", Sort.Direction.ASC)
				.named("store_designs_store_state"));

		IndexOperations categories = mongoTemplate.indexOps(CategoryDocument.class);
		categories.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("slug", Sort.Direction.ASC).unique()
				.named("categories_store_slug_unique"));
		categories.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("position", Sort.Direction.ASC)
				.named("categories_store_position"));

		IndexOperations products = mongoTemplate.indexOps(ProductDocument.class);
		products.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("slug", Sort.Direction.ASC).unique()
				.named("products_store_slug_unique"));
		products.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("sku", Sort.Direction.ASC).unique()
				.named("products_store_sku_unique"));
		products.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("categoryId", Sort.Direction.ASC)
				.on("status", Sort.Direction.ASC).named("products_store_category_status"));
		products.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("stock", Sort.Direction.ASC)
				.named("products_store_stock"));

		IndexOperations discounts = mongoTemplate.indexOps(DiscountDocument.class);
		discounts.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("code", Sort.Direction.ASC).unique()
				.named("discounts_store_code_unique"));

		IndexOperations customers = mongoTemplate.indexOps(CustomerDocument.class);
		customers.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("email", Sort.Direction.ASC).unique()
				.named("customers_store_email_unique"));
		customers.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("totalSpent", Sort.Direction.DESC)
				.named("customers_store_total_spent"));

		IndexOperations media = mongoTemplate.indexOps(MediaAssetDocument.class);
		media.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("kind", Sort.Direction.ASC)
				.named("media_assets_store_kind"));
		media.createIndex(new Index().on("sha256", Sort.Direction.ASC).named("media_assets_sha256"));

		IndexOperations movements = mongoTemplate.indexOps(StockMovementDocument.class);
		movements.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("productId", Sort.Direction.ASC)
				.on("at", Sort.Direction.DESC).named("stock_movements_store_product_at"));

		IndexOperations drafts = mongoTemplate.indexOps(WizardDraftDocument.class);
		drafts.createIndex(new Index().on("userId", Sort.Direction.ASC).unique().named("wizard_drafts_user_unique"));

		IndexOperations idempotency = mongoTemplate.indexOps(IdempotencyRecord.class);
		idempotency.createIndex(new Index().on("userId", Sort.Direction.ASC).on("scope", Sort.Direction.ASC)
				.on("key", Sort.Direction.ASC).unique().named("idempotency_user_scope_key_unique"));
		idempotency.createIndex(new Index().on("createdAt", Sort.Direction.ASC)
				.expire(86400L, TimeUnit.SECONDS).named("idempotency_ttl_24h"));
	}
}
