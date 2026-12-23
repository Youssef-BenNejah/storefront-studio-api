package com.attia.advanced_auth_api.store;

import java.time.Instant;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/**
 * Targeted updates of a store from background jobs and the domain endpoints. They bump {@code version} and
 * {@code updatedAt} like a normal save, so an admin holding an older ETag gets the usual 409, but they never
 * overwrite fields the job does not own (provisioning runs while the owner may already edit settings).
 */
@Component
public class StoreUpdater {
	private final MongoTemplate mongo;

	public StoreUpdater(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	public void apply(String storeId, Update update) {
		update.inc("version", 1).set("updatedAt", Instant.now());
		mongo.updateFirst(Query.query(Criteria.where("_id").is(storeId)), update, StoreDocument.class);
	}

	/** Like {@link #apply}, but only while the store still uses {@code domain}: a check can outlive a domain change. */
	public void applyToDomain(String storeId, String domain, Update update) {
		update.inc("version", 1).set("updatedAt", Instant.now());
		mongo.updateFirst(Query.query(Criteria.where("_id").is(storeId).and("domain.name").is(domain)), update,
				StoreDocument.class);
	}
}
