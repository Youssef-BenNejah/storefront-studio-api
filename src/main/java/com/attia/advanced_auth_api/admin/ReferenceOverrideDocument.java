package com.attia.advanced_auth_api.admin;

import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * V-10: one change to the static reference lists. {@code value} replaces (or adds) the entry whose {@code id} is
 * {@code itemId}; {@code removed} hides it. Unique on {@code (list, itemId)}.
 */
@Document(collection = "reference_overrides")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReferenceOverrideDocument {
	@Id
	private String id;
	private String list;
	private String itemId;
	private Map<String, Object> value;
	private boolean removed;
	private String changedBy;
	private Instant changedAt;
}
