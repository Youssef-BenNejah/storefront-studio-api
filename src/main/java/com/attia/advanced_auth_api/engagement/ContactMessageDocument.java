package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code contact_messages}: the storefront contact form's inbox. */
@Document(collection = "contact_messages")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ContactMessageDocument {
	public static final String NEW = "new";
	public static final String READ = "read";
	public static final String ARCHIVED = "archived";

	@Id
	private String id;
	private String storeId;
	private String name;
	private String email;
	private String message;
	private String status;
	private Instant createdAt;
}
