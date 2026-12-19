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
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserDocument {
	@Id
	private String id;
	private String email;
	private String fullName;
	private String passwordHash;
	private Role role;
	@Default
	private boolean enabled = true;
	@Default
	private boolean emailVerified = false;
	@Default
	private boolean locked = false;
	@Default
	private int failedAttempts = 0;
	private Instant lockExpiresAt;
	/** TOTP (A-14..A-18). The secrets are AES-GCM encrypted with {@code AppSecrets}. */
	private boolean twoFactorEnabled;
	private String twoFactorSecretEnc;
	private String twoFactorPendingSecretEnc;
	/** The last accepted 30 s step, so one code cannot be replayed. */
	private long twoFactorLastStep;
	/** SHA-256 hashes of the unused recovery codes. */
	@Default
	private java.util.List<String> recoveryCodeHashes = new java.util.ArrayList<>();
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;
}
