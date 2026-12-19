package com.attia.advanced_auth_api.customer;

import java.time.Instant;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/**
 * GDPR erase (O-06, U-12): personal data goes, ids and money stay so revenue reports still add up. One place so the
 * staff-side and the shopper-side erase cannot drift apart.
 */
public final class PiiEraser {
	public static final String NAME = "Deleted customer";

	private PiiEraser() {
	}

	public static String erasedEmail(String customerId) {
		return "erased-" + customerId + "@anonymised.invalid";
	}

	/** The customer row: name, e-mail, phone, address, notes and the shopper link are replaced or removed. */
	public static void eraseCustomer(MongoTemplate mongo, String storeId, String customerId) {
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new org.bson.types.ObjectId(customerId))
				.and("storeId").is(storeId)), new Update().set("name", NAME).set("email", erasedEmail(customerId))
						.unset("phone").unset("address").unset("notes").unset("shopperId")
						.set("tags", new java.util.ArrayList<String>()).set("marketingOptIn", false)
						.set("anonymisedAt", Instant.now()), CustomerDocument.class);
		scrubOrders(mongo, storeId, customerId);
	}

	/**
	 * Everything else a shopper left behind: wishlist, server carts, stock alerts, the newsletter row and contact
	 * messages are deleted, reviews keep their text but lose the author.
	 */
	public static void eraseTraces(MongoTemplate mongo, String storeId, String shopperId, String email) {
		if (shopperId != null) {
			Query mine = Query.query(Criteria.where("storeId").is(storeId).and("shopperId").is(shopperId));
			mongo.remove(mine, "wishlists");
			mongo.remove(mine, "carts");
			mongo.updateMulti(mine, new Update().set("name", "Anonymous").unset("shopperId"), "reviews");
		}
		if (email != null && !email.isBlank()) {
			Query byEmail = Query.query(Criteria.where("storeId").is(storeId).and("email").is(email));
			mongo.remove(byEmail, "stock_alerts");
			mongo.remove(byEmail, "newsletter_subscribers");
			mongo.remove(byEmail, "contact_messages");
		}
	}

	/** Orders keep their lines, totals, status and country; name, e-mail, phone, street and notes are blanked. */
	public static void scrubOrders(MongoTemplate mongo, String storeId, String customerId) {
		mongo.updateMulti(Query.query(Criteria.where("storeId").is(storeId).and("customerId").is(customerId)),
				new Update().set("customerName", NAME).set("email", erasedEmail(customerId)).unset("phone")
						.unset("customerNote").set("internalNote", "")
						.set("shippingAddress.address", "").set("shippingAddress.city", "")
						.set("shippingAddress.postalCode", ""), "orders");
	}
}
