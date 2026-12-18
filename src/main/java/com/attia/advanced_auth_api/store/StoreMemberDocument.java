package com.attia.advanced_auth_api.store;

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

/** BACKEND-API.md 4.2 {@code store_members}: links a platform user to a store with a role. */
@Document(collection = "store_members")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoreMemberDocument {
	public static final String ACTIVE = "active";

	@Id
	private String id;
	private String storeId;
	private String userId;
	private StoreRole role;
	@Builder.Default
	private String status = ACTIVE;
	private String invitedBy;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
}
