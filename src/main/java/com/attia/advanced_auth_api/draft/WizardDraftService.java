package com.attia.advanced_auth_api.draft;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** D-01 … D-03: load, save and discard the caller's wizard draft. */
@Service
public class WizardDraftService {
	static final Set<String> ALLOWED_KEYS = Set.of("identity", "domain", "design", "admin", "settings",
			"productCount", "step");
	private static final Pattern SAFE_KEY = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
	private static final int MAX_BYTES = 2_500_000;
	private static final int MAX_DEPTH = 12;

	private static final int HISTORY_KEEP = 20;

	private final WizardDraftRepository repository;
	private final WizardDraftSnapshotRepository history;
	private final ObjectMapper mapper = new ObjectMapper();

	public WizardDraftService(WizardDraftRepository repository, WizardDraftSnapshotRepository history) {
		this.repository = repository;
		this.history = history;
	}

	public record HistoryEntry(String id, Instant savedAt, int step, String name) {
	}

	/** D-04: the last 20 different auto-saves, newest first. */
	public List<HistoryEntry> history(String userId) {
		return history.findByUserIdOrderBySavedAtDesc(userId).stream().map(h -> new HistoryEntry(h.getId(),
				h.getSavedAt(), h.getStep(), nameOf(h.getData()))).toList();
	}

	/** Makes an earlier auto-save the current draft again (the state it replaces is kept in the history). */
	public Map<String, Object> restore(String userId, String snapshotId) {
		WizardDraftSnapshot snap = history.findByIdAndUserId(snapshotId, userId).orElseThrow(
				() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "That auto-save does not exist"));
		Map<String, Object> body = new LinkedHashMap<>(snap.getData());
		body.put("step", snap.getStep());
		save(userId, body);
		return current(userId);
	}

	private static String nameOf(Map<String, Object> data) {
		if (data != null && data.get("identity") instanceof Map<?, ?> identity
				&& identity.get("name") instanceof String name) {
			return name;
		}
		return "";
	}

	private void snapshot(String userId, WizardDraftDocument previous) {
		if (previous == null || previous.getData() == null) {
			return;
		}
		List<WizardDraftSnapshot> all = history.findByUserIdOrderBySavedAtDesc(userId);
		if (!all.isEmpty() && previous.getData().equals(all.get(0).getData())
				&& previous.getStep() == all.get(0).getStep()) {
			return;
		}
		history.save(WizardDraftSnapshot.builder().userId(userId).step(previous.getStep())
				.data(previous.getData()).savedAt(Instant.now()).build());
		List<WizardDraftSnapshot> newest = history.findByUserIdOrderBySavedAtDesc(userId);
		if (newest.size() > HISTORY_KEEP) {
			history.deleteAll(newest.subList(HISTORY_KEEP, newest.size()));
		}
	}

	/** @return the stored wizard data plus {@code step} */
	public Map<String, Object> current(String userId) {
		WizardDraftDocument draft = repository.findByUserId(userId).orElseThrow(
				() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "No draft saved"));
		Map<String, Object> out = new LinkedHashMap<>(draft.getData());
		out.put("step", draft.getStep());
		return out;
	}

	public void save(String userId, Map<String, Object> body) {
		if (body == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Request body is required");
		}
		List<FieldIssue> errors = new ArrayList<>();
		for (String key : body.keySet()) {
			if (!ALLOWED_KEYS.contains(key)) {
				errors.add(new FieldIssue(key, "is not a known wizard field"));
			}
		}
		Object stepValue = body.get("step");
		int step = 0;
		if (stepValue instanceof Number number && number.intValue() >= 0 && number.intValue() <= 50) {
			step = number.intValue();
		} else if (stepValue != null) {
			errors.add(new FieldIssue("step", "must be a number between 0 and 50"));
		}
		checkKeys(body, "", 0, errors);
		if (!errors.isEmpty()) {
			FieldIssue first = errors.get(0);
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					first.field() + ": " + first.message(), errors);
		}
		try {
			if (mapper.writeValueAsBytes(body).length > MAX_BYTES) {
				throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.BAD_REQUEST,
						"The draft is too large");
			}
		} catch (JsonProcessingException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Malformed draft");
		}
		Map<String, Object> data = new LinkedHashMap<>(body);
		data.remove("step");
		// the wizard never stores a password server-side (the admin account is the platform account)
		if (data.get("admin") instanceof Map<?, ?> admin) {
			Map<String, Object> cleaned = new LinkedHashMap<>();
			admin.forEach((k, v) -> {
				if (!"password".equals(String.valueOf(k))) {
					cleaned.put(String.valueOf(k), v);
				}
			});
			data.put("admin", cleaned);
		}
		WizardDraftDocument draft = repository.findByUserId(userId)
				.orElseGet(() -> WizardDraftDocument.builder().userId(userId).build());
		boolean changed = draft.getData() != null && (!draft.getData().equals(data) || draft.getStep() != step);
		if (changed) {
			snapshot(userId, draft);
		}
		draft.setData(data);
		draft.setStep(step);
		repository.save(draft);
	}

	public void discard(String userId) {
		repository.deleteByUserId(userId);
		history.deleteByUserId(userId);
	}

	/** Mongo rejects keys with dots or a leading dollar sign; also bounds the nesting depth. */
	private void checkKeys(Object value, String path, int depth, List<FieldIssue> errors) {
		if (depth > MAX_DEPTH) {
			errors.add(new FieldIssue(path, "is nested too deeply"));
			return;
		}
		if (value instanceof Map<?, ?> map) {
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				String key = String.valueOf(entry.getKey());
				String next = path.isEmpty() ? key : path + "." + key;
				if (!SAFE_KEY.matcher(key).matches()) {
					errors.add(new FieldIssue(next, "has an invalid key"));
				} else {
					checkKeys(entry.getValue(), next, depth + 1, errors);
				}
			}
		} else if (value instanceof List<?> list) {
			for (int i = 0; i < list.size(); i++) {
				checkKeys(list.get(i), path + "[" + i + "]", depth + 1, errors);
			}
		}
	}
}
