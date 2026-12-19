package com.attia.advanced_auth_api.team;

import com.attia.advanced_auth_api.store.StoreRole;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** R-11: a pending team invitation. Only the SHA-256 of the 7-day token is stored. */
@Document(collection = "store_invitations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoreInvitationDocument {
	@Id
	private String id;
	private String storeId;
	private String email;
	private StoreRole role;
	private String tokenHash;
	private String invitedBy;
	private Instant expiresAt;
	@CreatedDate
	private Instant createdAt;
}
