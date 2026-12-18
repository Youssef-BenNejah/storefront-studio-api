package com.attia.advanced_auth_api.document;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "refresh_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefreshTokenDocument {
	@Id
	private String id;
	private String tokenHash;
	private String userId;
	/** Identifies one login session; every rotation of a token keeps the same family. */
	private String family;
	private String ip;
	private String userAgent;
	/** When the session (family) started; copied on every rotation. */
	private Instant sessionStartedAt;
	private Instant lastUsedAt;
	/** Set when this token was exchanged for a new one; see the reuse grace window in AuthService. */
	private Instant rotatedAt;
	private Instant expiresAt;
	@Default
	private boolean revoked = false;
	@CreatedDate
	private Instant createdAt;
}
