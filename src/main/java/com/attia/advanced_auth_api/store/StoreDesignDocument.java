package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.design.DesignConfig;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.3 {@code store_designs}: one document per saved design version. */
@Document(collection = "store_designs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoreDesignDocument {
	public static final String DRAFT = "draft";
	public static final String PUBLISHED = "published";
	public static final String ARCHIVED = "archived";

	@Id
	private String id;
	private String storeId;
	private int version;
	private String state;
	private DesignConfig config;
	private Integer uniquenessScore;
	private Instant publishedAt;
	private String publishedBy;
	private String note;
	/** Bumped on every draft autosave; the ETag of Q-02 is built from it (optimistic concurrency). */
	private int revision;
	private String updatedBy;
	@CreatedDate
	private Instant createdAt;
	private Instant updatedAt;
}
