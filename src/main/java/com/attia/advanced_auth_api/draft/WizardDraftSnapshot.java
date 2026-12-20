package com.attia.advanced_auth_api.draft;

import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/** D-04: one earlier auto-save of a wizard draft; the last 20 per user are kept. */
@Document(collection = "wizard_draft_history")
@CompoundIndex(name = "user_savedAt", def = "{'userId': 1, 'savedAt': -1}")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WizardDraftSnapshot {
	@Id
	private String id;
	private String userId;
	private int step;
	private Map<String, Object> data;
	private Instant savedAt;
}
