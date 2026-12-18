package com.attia.advanced_auth_api.dto;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SessionResponse {
	/** The session (token family) id; stable across refresh rotations. */
	private String id;
	private String ip;
	private String userAgent;
	private String deviceLabel;
	private Instant createdAt;
	private Instant lastUsedAt;
	private boolean current;
}
