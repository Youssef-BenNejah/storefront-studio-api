package com.attia.advanced_auth_api.notification;

import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/** S-01 … S-04. Notifications belong to the store (everyone with access sees the same bell). */
@Service
public class NotificationService {
	private static final int MAX = 50;
	private final MongoTemplate mongo;
	private final NotificationHub hub;

	public NotificationService(MongoTemplate mongo, NotificationHub hub) {
		this.mongo = mongo;
		this.hub = hub;
	}

	public record NotificationView(String id, String type, String title, String body, String link, boolean read,
			Instant createdAt) {
	}

	public record NotificationList(List<NotificationView> items, long unread) {
	}

	/** Saves a notification and pushes it to the open admin screens of that store. */
	public NotificationView create(String storeId, String type, String title, String body, String link) {
		NotificationDocument saved = mongo.insert(NotificationDocument.builder().storeId(storeId).type(type)
				.title(title).body(body).link(link).createdAt(Instant.now()).build());
		NotificationView view = view(saved);
		hub.publish(storeId, type, view);
		return view;
	}

	public NotificationList list(String storeId, boolean unreadOnly, int limit) {
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (unreadOnly) {
			criteria = criteria.and("readAt").is(null);
		}
		List<NotificationView> items = mongo.find(Query.query(criteria).with(Sort.by(Sort.Direction.DESC, "createdAt"))
				.limit(Math.max(1, Math.min(limit, MAX))), NotificationDocument.class).stream()
				.map(NotificationService::view).toList();
		long unread = mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("readAt").is(null)),
				NotificationDocument.class);
		return new NotificationList(items, unread);
	}

	public boolean markRead(String storeId, String id) {
		if (!ObjectId.isValid(id)) {
			return false;
		}
		return mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(id)).and("storeId").is(storeId)),
				new Update().set("readAt", Instant.now()), NotificationDocument.class).getMatchedCount() == 1;
	}

	public long markAllRead(String storeId) {
		return mongo.updateMulti(Query.query(Criteria.where("storeId").is(storeId).and("readAt").is(null)),
				new Update().set("readAt", Instant.now()), NotificationDocument.class).getModifiedCount();
	}

	private static NotificationView view(NotificationDocument d) {
		return new NotificationView(d.getId(), d.getType(), d.getTitle(), d.getBody(), d.getLink(),
				d.getReadAt() != null, d.getCreatedAt());
	}
}
