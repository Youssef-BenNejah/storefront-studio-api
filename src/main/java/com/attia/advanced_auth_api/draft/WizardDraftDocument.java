package com.attia.advanced_auth_api.draft;

import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md section 5.D: the one auto-saved wizard draft of a user ({@code wizard_drafts}). */
@Document(collection = "wizard_drafts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WizardDraftDocument {
	@Id
	private String id;
	private String userId;
	private int step;
	/** The wizard data without the password (identity, domain, design, settings, productCount, admin). */
	private Map<String, Object> data;
	@LastModifiedDate
	private Instant updatedAt;
}
