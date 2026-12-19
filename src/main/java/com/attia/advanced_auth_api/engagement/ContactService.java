package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.Issues;
import com.attia.advanced_auth_api.notification.NotificationService;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * T-52: the storefront contact form. A filled-in {@code honeypot} field (hidden from people) marks a bot: it gets
 * the same success answer and nothing is stored or sent.
 */
@Service
public class ContactService {
	private static final Logger log = LoggerFactory.getLogger(ContactService.class);
	public static final Set<String> STATUSES = Set.of("new", "read", "archived");

	public record MessageView(String id, String name, String email, String message, String status,
			Instant createdAt) {
	}

	private final MongoTemplate mongo;
	private final MailService mail;
	private final NotificationService notifications;

	public ContactService(MongoTemplate mongo, MailService mail, NotificationService notifications) {
		this.mongo = mongo;
		this.mail = mail;
		this.notifications = notifications;
	}

	/** @return true when the message was kept, false when it was dropped as spam */
	public boolean submit(StoreDocument store, String name, String email, String message, String honeypot) {
		if (honeypot != null && !honeypot.isBlank()) {
			return false;
		}
		Issues issues = new Issues();
		String cleanName = name == null ? "" : name.trim();
		String cleanEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
		String cleanMessage = message == null ? "" : message.trim();
		if (cleanName.isEmpty() || cleanName.length() > 100) {
			issues.add("name", "is required (100 characters at most)");
		}
		if (!NewsletterService.EMAIL.matcher(cleanEmail).matches() || cleanEmail.length() > 254) {
			issues.add("email", "must be a valid e-mail address");
		}
		if (cleanMessage.length() < 5 || cleanMessage.length() > 2000) {
			issues.add("message", "must be between 5 and 2000 characters");
		}
		issues.throwIfAny();
		ContactMessageDocument saved = mongo.insert(ContactMessageDocument.builder().storeId(store.getId())
				.name(cleanName).email(cleanEmail).message(cleanMessage).status(ContactMessageDocument.NEW)
				.createdAt(Instant.now()).build());
		try {
			notifications.create(store.getId(), "contact.new", "New message from " + cleanName,
					cleanMessage.length() > 120 ? cleanMessage.substring(0, 120) + "…" : cleanMessage,
					"/contact-messages/" + saved.getId());
			String to = store.getSettings() == null ? null : store.getSettings().getNotificationEmail();
			if (to != null && !to.isBlank()) {
				mail.sendContactMessage(to, store.getIdentity().getName(), cleanName, cleanEmail, cleanMessage);
			}
		} catch (RuntimeException ex) {
			log.warn("Contact message {} saved but a side effect failed: {}", saved.getId(), ex.toString());
		}
		return true;
	}

	public Page<MessageView> list(String storeId, String status, Pageable pageable) {
		Criteria criteria = Criteria.where("storeId").is(storeId);
		if (status != null && !status.isBlank()) {
			if (!STATUSES.contains(status)) {
				throw new Issues().add("status", "must be new, read or archived").asException();
			}
			criteria = criteria.and("status").is(status);
		}
		Query query = Query.query(criteria);
		long total = mongo.count(query, ContactMessageDocument.class);
		List<MessageView> rows = mongo.find(Query.of(query).with(PageRequest.of(pageable.getPageNumber(),
				pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "createdAt"))), ContactMessageDocument.class)
				.stream().map(ContactService::view).toList();
		return PageableExecutionUtils.getPage(rows, pageable, () -> total);
	}

	public MessageView setStatus(String storeId, String id, String status) {
		if (!STATUSES.contains(status == null ? "" : status)) {
			throw new Issues().add("status", "must be new, read or archived").asException();
		}
		ContactMessageDocument doc = ObjectId.isValid(id) ? mongo.findAndModify(Query.query(Criteria.where("_id")
				.is(new ObjectId(id)).and("storeId").is(storeId)), new Update().set("status", status),
				org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true),
				ContactMessageDocument.class) : null;
		if (doc == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Message not found");
		}
		return view(doc);
	}

	public void delete(String storeId, String id) {
		long removed = ObjectId.isValid(id) ? mongo.remove(Query.query(Criteria.where("_id").is(new ObjectId(id))
				.and("storeId").is(storeId)), ContactMessageDocument.class).getDeletedCount() : 0;
		if (removed == 0) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Message not found");
		}
	}

	static MessageView view(ContactMessageDocument d) {
		return new MessageView(d.getId(), d.getName(), d.getEmail(), d.getMessage(), d.getStatus(),
				d.getCreatedAt());
	}
}
