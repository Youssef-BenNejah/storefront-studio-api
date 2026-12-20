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
import com.attia.advanced_auth_api.notification.NotificationDocument;
import com.attia.advanced_auth_api.order.OrderDocument;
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
		// storefront listing: one index per sort, all led by the equality fields and categoryId so a $in over
		// the visible categories can merge-sort straight off the index
		for (Object[] sort : new Object[][] { { "_id", 1, "id" }, { "price", 1, "price_asc" }, { "price", -1, "price_desc" },
				{ "rating", -1, "rating" } }) {
			Index index = new Index().on("storeId", Sort.Direction.ASC).on("deletedAt", Sort.Direction.ASC)
					.on("status", Sort.Direction.ASC).on("categoryId", Sort.Direction.ASC);
			if (!"_id".equals(sort[0])) {
				index = index.on((String) sort[0], (int) sort[1] == 1 ? Sort.Direction.ASC : Sort.Direction.DESC);
			}
			products.createIndex(index.on("_id", Sort.Direction.ASC).named("products_listing_" + sort[2]));
		}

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

		IndexOperations orders = mongoTemplate.indexOps(OrderDocument.class);
		orders.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("number", Sort.Direction.ASC).unique()
				.named("orders_store_number_unique"));
		orders.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("placedAt", Sort.Direction.DESC)
				.named("orders_store_placed"));
		orders.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("status", Sort.Direction.ASC)
				.on("placedAt", Sort.Direction.DESC).named("orders_store_status_placed"));
		orders.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("customerId", Sort.Direction.ASC)
				.named("orders_store_customer"));

		IndexOperations notifications = mongoTemplate.indexOps(NotificationDocument.class);
		notifications.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
				.named("notifications_store_created"));

		storeDesigns.createIndex(new Index().on("storeId", Sort.Direction.ASC).unique()
				.partial(org.springframework.data.mongodb.core.index.PartialIndexFilter.of(
						org.springframework.data.mongodb.core.query.Criteria.where("state").is("draft")))
				.named("store_designs_one_draft_per_store"));

		IndexOperations invitations = mongoTemplate.indexOps(
				com.attia.advanced_auth_api.team.StoreInvitationDocument.class);
		invitations.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("email", Sort.Direction.ASC)
				.unique().named("store_invitations_store_email_unique"));
		invitations.createIndex(new Index().on("tokenHash", Sort.Direction.ASC).unique()
				.named("store_invitations_token_unique"));
		invitations.createIndex(new Index().on("email", Sort.Direction.ASC).named("store_invitations_email"));

		IndexOperations audit = mongoTemplate.indexOps(com.attia.advanced_auth_api.document.AuditLogDocument.class);
		audit.createIndex(new Index().on("storeId", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC)
				.sparse().named("audit_logs_store_created"));

		IndexOperations drafts = mongoTemplate.indexOps(WizardDraftDocument.class);
		drafts.createIndex(new Index().on("userId", Sort.Direction.ASC).unique().named("wizard_drafts_user_unique"));

		IndexOperations idempotency = mongoTemplate.indexOps(IdempotencyRecord.class);
		idempotency.createIndex(new Index().on("userId", Sort.Direction.ASC).on("scope", Sort.Direction.ASC)
				.on("key", Sort.Direction.ASC).unique().named("idempotency_user_scope_key_unique"));
		idempotency.createIndex(new Index().on("createdAt", Sort.Direction.ASC)
				.expire(86400L, TimeUnit.SECONDS).named("idempotency_ttl_24h"));
		phase6Indexes();
	}

	private static Index asc(String name, String... fields) {
		Index index = new Index().named(name);
		for (String field : fields) {
			index.on(field, Sort.Direction.ASC);
		}
		return index;
	}

	private static Index ttl(String name, String field, long seconds) {
		return new Index().on(field, Sort.Direction.ASC).expire(seconds, TimeUnit.SECONDS).named(name);
	}

	/** Phase 6: shoppers, carts, wishlists, engagement, analytics, webhooks and super-admin collections. */
	private void phase6Indexes() {
		var partialShopper = org.springframework.data.mongodb.core.index.PartialIndexFilter.of(
				org.springframework.data.mongodb.core.query.Criteria.where("shopperId").exists(true));
		var partialToken = org.springframework.data.mongodb.core.index.PartialIndexFilter.of(
				org.springframework.data.mongodb.core.query.Criteria.where("tokenHash").exists(true));

		mongoTemplate.indexOps("shoppers").createIndex(asc("shoppers_store_email_unique", "storeId", "email")
				.unique());
		mongoTemplate.indexOps("shoppers").createIndex(asc("shoppers_customer", "storeId", "customerId"));
		mongoTemplate.indexOps("shopper_refresh_tokens").createIndex(asc("shopper_refresh_hash_unique", "tokenHash")
				.unique());
		mongoTemplate.indexOps("shopper_refresh_tokens").createIndex(ttl("shopper_refresh_ttl", "expiresAt", 0));
		mongoTemplate.indexOps("shopper_refresh_tokens").createIndex(asc("shopper_refresh_family", "shopperId",
				"family"));
		mongoTemplate.indexOps("shopper_resets").createIndex(asc("shopper_reset_hash_unique", "tokenHash").unique());
		mongoTemplate.indexOps("shopper_resets").createIndex(ttl("shopper_reset_ttl", "expiresAt", 0));

		mongoTemplate.indexOps("carts").createIndex(ttl("carts_ttl", "expiresAt", 0));
		mongoTemplate.indexOps("carts").createIndex(asc("carts_store_shopper_unique", "storeId", "shopperId").unique()
				.partial(partialShopper));
		mongoTemplate.indexOps("carts").createIndex(asc("carts_store_token", "storeId", "tokenHash")
				.partial(partialToken));
		mongoTemplate.indexOps("wishlists").createIndex(ttl("wishlists_ttl", "expiresAt", 0));
		mongoTemplate.indexOps("wishlists").createIndex(asc("wishlists_store_shopper_unique", "storeId", "shopperId")
				.unique().partial(partialShopper));
		mongoTemplate.indexOps("wishlists").createIndex(asc("wishlists_store_token", "storeId", "tokenHash")
				.partial(partialToken));

		mongoTemplate.indexOps("share_links").createIndex(asc("share_links_code_unique", "storeId", "code").unique());
		mongoTemplate.indexOps("share_links").createIndex(asc("share_links_product_unique", "storeId", "productId")
				.unique());
		mongoTemplate.indexOps("reviews").createIndex(asc("reviews_store_product_status", "storeId", "productId",
				"status"));
		mongoTemplate.indexOps("reviews").createIndex(asc("reviews_store_status", "storeId", "status", "createdAt"));
		mongoTemplate.indexOps("newsletter_subscribers").createIndex(asc("newsletter_store_email_unique", "storeId",
				"email").unique());
		mongoTemplate.indexOps("contact_messages").createIndex(asc("contact_store_created", "storeId", "createdAt"));
		mongoTemplate.indexOps("stock_alerts").createIndex(asc("stock_alerts_unique", "storeId", "productId",
				"email").unique());
		mongoTemplate.indexOps("stock_alerts").createIndex(asc("stock_alerts_pending", "notifiedAt", "productId"));

		mongoTemplate.indexOps("analytics_events").createIndex(asc("analytics_events_store_at", "storeId", "at"));
		mongoTemplate.indexOps("analytics_events").createIndex(ttl("analytics_events_ttl", "at", 400L * 86400));
		mongoTemplate.indexOps("analytics_daily").createIndex(asc("analytics_daily_unique", "storeId", "date")
				.unique());

		mongoTemplate.indexOps("webhook_endpoints").createIndex(asc("webhook_endpoints_store", "storeId"));
		mongoTemplate.indexOps("webhook_deliveries").createIndex(asc("webhook_deliveries_due", "state",
				"nextAttemptAt"));
		mongoTemplate.indexOps("webhook_deliveries").createIndex(asc("webhook_deliveries_endpoint", "endpointId",
				"createdAt"));
		mongoTemplate.indexOps("webhook_inbox").createIndex(asc("webhook_inbox_unique", "provider", "eventId")
				.unique());

		mongoTemplate.indexOps("reference_overrides").createIndex(asc("reference_overrides_unique", "list", "itemId")
				.unique());
	}
}
