package com.attia.advanced_auth_api.catalog;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.5 {@code categories}. Managed by the N-* endpoints. */
@Document(collection = "categories")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CategoryDocument {
	@Id
	private String id;
	private String storeId;
	private String name;
	private String slug;
	private String description;
	private ArtDescriptor art;
	private String imageAssetId;
	private int position;
	@Builder.Default
	private boolean visible = true;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
}
