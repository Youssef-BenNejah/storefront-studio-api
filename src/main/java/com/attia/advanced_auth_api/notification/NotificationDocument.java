package com.attia.advanced_auth_api.notification;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.7 {@code notifications}. Phase 3 writes {@code order.new}; the read endpoints arrive in phase 4. */
@Document(collection = "notifications")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationDocument {
	@Id
	private String id;
	private String storeId;
	private String userId;
	private String type;
	private String title;
	private String body;
	private String link;
	private Instant readAt;
	private Instant createdAt;
}
