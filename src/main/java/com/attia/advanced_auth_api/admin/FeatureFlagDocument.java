package com.attia.advanced_auth_api.admin;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** V-12: a platform feature flag; the {@code _id} is the flag name (for example {@code DEMO_MODE}). */
@Document(collection = "feature_flags")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FeatureFlagDocument {
	@Id
	private String id;
	private boolean enabled;
	private String changedBy;
	private Instant changedAt;
}
