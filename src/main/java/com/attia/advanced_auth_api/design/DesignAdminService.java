package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreDesignDocument;
import com.attia.advanced_auth_api.store.StoreDesignRepository;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreDtos.OtherDesign;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreService;
import com.attia.advanced_auth_api.util.AppSecrets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Q-01 … Q-09 and E-07: the Appearance editor's server side. One {@code draft} row per store is autosaved,
 * publishing promotes it and archives the previous published row (the history), restoring copies an old version
 * back into the draft.
 */
@Service
public class DesignAdminService {
	static final String PREVIEW_LABEL = "design-preview";
	static final long PREVIEW_TTL_SECONDS = 3600;
	static final int HISTORY_LIMIT = 20;

	private final MongoTemplate mongo;
	private final StoreDesignRepository designs;
	private final DesignValidator validator;
	private final UniquenessEngine uniqueness;
	private final StoreService storeService;
	private final AuditService audit;
	private final AppSecrets secrets;
	private final AppProperties app;

	private com.attia.advanced_auth_api.webhook.WebhookService webhooks;

	/** Outbound webhooks (R-30); optional so the service also works without the webhook module. */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	void setWebhooks(com.attia.advanced_auth_api.webhook.WebhookService webhooks) {
		this.webhooks = webhooks;
	}

	private void emit(String storeId, String type, java.util.Map<String, Object> data) {
		if (webhooks != null) {
			webhooks.emit(storeId, type, data);
		}
	}

	public DesignAdminService(MongoTemplate mongo, StoreDesignRepository designs, DesignValidator validator,
			UniquenessEngine uniqueness, StoreService storeService, AuditService audit, AppSecrets secrets,
			AppProperties app) {
		this.mongo = mongo;
		this.designs = designs;
		this.validator = validator;
		this.uniqueness = uniqueness;
		this.storeService = storeService;
		this.audit = audit;
		this.secrets = secrets;
		this.app = app;
	}

	public record PublishedView(int version, DesignConfig config, Instant publishedAt, Integer uniquenessScore) {
	}

	public record DraftView(int version, DesignConfig config, Instant updatedAt, String etag) {
	}

	public record DesignState(PublishedView published, DraftView draft) {
	}

	public record HistoryEntry(int version, String state, Instant publishedAt, String publishedBy, String note,
			Integer uniquenessScore, String thumbnail) {
	}

	public record VersionView(int version, String state, DesignConfig config, Instant publishedAt, String note) {
	}

	public record PublishResult(int version, Integer uniquenessScore, Instant publishedAt) {
	}

	public record PreviewToken(String token, String url, Instant expiresAt) {
	}

	// ------------------------------------------------------------------ Q-01

	public DesignState state(StoreDocument store) {
		StoreDesignDocument published = designs.findByStoreIdAndVersion(store.getId(),
				store.getPublishedDesignVersion() == null ? -1 : store.getPublishedDesignVersion()).orElse(null);
		StoreDesignDocument draft = findDraft(store.getId()).orElse(null);
		return new DesignState(published == null ? null : new PublishedView(published.getVersion(),
				published.getConfig(), published.getPublishedAt(), published.getUniquenessScore()),
				draft == null ? null : draftView(draft));
	}

	private static DraftView draftView(StoreDesignDocument d) {
		return new DraftView(d.getVersion(), d.getConfig(), d.getUpdatedAt() == null ? d.getCreatedAt()
				: d.getUpdatedAt(), etag(d));
	}

	public static String etag(StoreDesignDocument draft) {
		return "\"d" + draft.getVersion() + "r" + draft.getRevision() + "\"";
	}

	// ------------------------------------------------------------------ Q-02 / Q-03

	/** Saves the editor state. {@code ifMatch} is the ETag of the draft the client last saw (or absent). */
	public String saveDraft(StoreDocument store, String userId, DesignConfig config, String ifMatch) {
		requireValid(config);
		String storeId = store.getId();
		boolean checked = ifMatch != null && !ifMatch.isBlank() && !"*".equals(ifMatch.trim());
		Optional<StoreDesignDocument> existing = findDraft(storeId);
		if (existing.isEmpty()) {
			if (checked) {
				throw stale();
			}
			return etag(insertDraft(storeId, config, userId));
		}
		StoreDesignDocument draft = existing.get();
		if (checked && !etag(draft).equals(ifMatch.trim())) {
			throw stale();
		}
		StoreDesignDocument saved = mongo.findAndModify(Query.query(Criteria.where("_id")
				.is(new ObjectId(draft.getId())).and("state").is(StoreDesignDocument.DRAFT)
				.and("revision").is(draft.getRevision())),
				new Update().set("config", config).set("updatedAt", Instant.now()).set("updatedBy", userId)
						.inc("revision", 1),
				FindAndModifyOptions.options().returnNew(true), StoreDesignDocument.class);
		if (saved == null) {
			throw stale();
		}
		return etag(saved);
	}

	public void discard(String storeId) {
		mongo.remove(Query.query(Criteria.where("storeId").is(storeId).and("state")
				.is(StoreDesignDocument.DRAFT)), StoreDesignDocument.class);
	}

	// ------------------------------------------------------------------ Q-04

	public PublishResult publish(StoreDocument store, StoreRole role, String userId, String note, boolean force,
			String ip, String agent) {
		String storeId = store.getId();
		StoreDesignDocument draft = findDraft(storeId).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
				ErrorCode.CONFLICT, "There are no unpublished changes"));
		requireValid(draft.getConfig());
		List<FieldIssue> failures = validator.contrastFailures(draft.getConfig().getPalette());
		if (!failures.isEmpty() && !(force && role == StoreRole.OWNER)) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.CONTRAST_FAILED,
					failures.get(0).message(), failures);
		}
		String cleanNote = note == null || note.isBlank() ? null : note.trim().substring(0, Math.min(note.trim()
				.length(), 200));
		int score = scoreAgainstSiblings(store, draft.getConfig());
		Instant now = Instant.now();
		promote(store, draft, score, now, userId, cleanNote);
		audit.logStore(userId, storeId, draft.getId(), AuditAction.DESIGN_PUBLISHED, ip, agent);
		emit(storeId, "design.published", java.util.Map.of("version", draft.getVersion()));
		return new PublishResult(draft.getVersion(), score, now);
	}

	private void promote(StoreDocument store, StoreDesignDocument draft, int score, Instant now, String userId,
			String note) {
		String storeId = store.getId();
		long claimed = mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(draft.getId()))
				.and("state").is(StoreDesignDocument.DRAFT)),
				new Update().set("state", StoreDesignDocument.PUBLISHED).set("publishedAt", now)
						.set("publishedBy", userId).set("note", note).set("uniquenessScore", score),
				StoreDesignDocument.class).getModifiedCount();
		if (claimed != 1) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.STALE_VERSION,
					"The draft changed while publishing, reload and try again");
		}
		mongo.updateMulti(Query.query(Criteria.where("storeId").is(storeId).and("state")
				.is(StoreDesignDocument.PUBLISHED).and("_id").ne(new ObjectId(draft.getId()))),
				new Update().set("state", StoreDesignDocument.ARCHIVED), StoreDesignDocument.class);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(storeId))),
				new Update().set("publishedDesignVersion", draft.getVersion()).set("uniquenessScore", score)
						.currentDate("updatedAt"), StoreDocument.class);
	}

	private int scoreAgainstSiblings(StoreDocument store, DesignConfig config) {
		List<DesignConfig> others = storeService.designsOfUser(store.getOwnerId(), null).stream()
				.filter(o -> !o.storeId().equals(store.getId())).map(OtherDesign::design).toList();
		return uniqueness.computeUniqueness(config, others);
	}

	// ------------------------------------------------------------------ Q-05 / Q-06

	public List<HistoryEntry> history(String storeId) {
		Query query = Query.query(Criteria.where("storeId").is(storeId).and("state")
				.in(StoreDesignDocument.PUBLISHED, StoreDesignDocument.ARCHIVED))
				.with(Sort.by(Sort.Direction.DESC, "version")).limit(HISTORY_LIMIT);
		query.fields().exclude("config");
		return mongo.find(query, StoreDesignDocument.class).stream().map(d -> new HistoryEntry(d.getVersion(),
				d.getState(), d.getPublishedAt(), d.getPublishedBy(), d.getNote(), d.getUniquenessScore(), null))
				.toList();
	}

	public VersionView version(String storeId, int version) {
		StoreDesignDocument d = historical(storeId, version);
		return new VersionView(d.getVersion(), d.getState(), d.getConfig(), d.getPublishedAt(), d.getNote());
	}

	private StoreDesignDocument historical(String storeId, int version) {
		return designs.findByStoreIdAndVersion(storeId, version)
				.filter(d -> !StoreDesignDocument.DRAFT.equals(d.getState()))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
						"That version does not exist"));
	}

	// ------------------------------------------------------------------ Q-07

	/** Copies an old version into the draft (replacing unpublished edits); optionally publishes it right away. */
	public DesignState restore(StoreDocument store, StoreRole role, String userId, int version, boolean publish,
			String ip, String agent) {
		StoreDesignDocument source = historical(store.getId(), version);
		DesignConfig copy = source.getConfig().copy();
		Optional<StoreDesignDocument> draft = findDraft(store.getId());
		if (draft.isPresent()) {
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(draft.get().getId()))),
					new Update().set("config", copy).set("updatedAt", Instant.now()).set("updatedBy", userId)
							.inc("revision", 1), StoreDesignDocument.class);
		} else {
			insertDraft(store.getId(), copy, userId);
		}
		audit.logStore(userId, store.getId(), source.getId(), AuditAction.DESIGN_RESTORED, ip, agent);
		if (publish) {
			publish(store, role, userId, "Restored version " + version, false, ip, agent);
			return state(reload(store.getId()));
		}
		return state(store);
	}

	private StoreDocument reload(String storeId) {
		return mongo.findById(storeId, StoreDocument.class);
	}

	// ------------------------------------------------------------------ Q-09

	/** Copy edits (hero, announcement) go live at once as a new published version. */
	public PublishResult patchContent(StoreDocument store, String userId, DesignConfig.Content patch, String ip,
			String agent) {
		return patchPublished(store, userId, "Copy edit", config -> applyContent(config.getContent(), patch), ip,
				agent);
	}

	/** Q-10: replaces the section order, enabled flags and variants (all 13 ids, each exactly once). */
	public PublishResult patchSections(StoreDocument store, String userId, List<DesignConfig.Section> sections,
			String ip, String agent) {
		if (sections == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "sections: is required");
		}
		return patchPublished(store, userId, "Section layout", config -> config.setSections(
				sections.stream().map(x -> new DesignConfig.Section(x.getId(), x.isEnabled(), x.getVariant()))
						.collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new))), ip, agent);
	}

	/** Q-11: light, dark or both. */
	public PublishResult patchThemeMode(StoreDocument store, String userId, String darkMode, String ip,
			String agent) {
		if (darkMode == null || !List.of("light", "dark", "both").contains(darkMode)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"darkMode: must be light, dark or both",
					List.of(new com.attia.advanced_auth_api.exception.FieldIssue("darkMode",
							"must be light, dark or both")));
		}
		return patchPublished(store, userId, "Theme mode", config -> config.setDarkMode(darkMode), ip, agent);
	}

	/** Publishes a new version made of the current one with {@code change} applied (and the open draft too). */
	private PublishResult patchPublished(StoreDocument store, String userId, String note,
			java.util.function.Consumer<DesignConfig> change, String ip, String agent) {
		StoreDesignDocument current = designs.findByStoreIdAndVersion(store.getId(),
				store.getPublishedDesignVersion() == null ? -1 : store.getPublishedDesignVersion())
				.orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
						"The store has no published design"));
		DesignConfig next = current.getConfig().copy();
		change.accept(next);
		requireValid(next);
		// keep unpublished edits in step so the next autosave does not undo the change
		findDraft(store.getId()).ifPresent(draft -> {
			DesignConfig edited = draft.getConfig();
			change.accept(edited);
			if (edited.equals(next)) {
				// nothing else was being edited: the draft is now the published design, so the editor must not
				// keep offering "Publish changes"
				discard(store.getId());
				return;
			}
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(draft.getId()))),
					new Update().set("config", edited).inc("revision", 1).set("updatedAt", Instant.now()),
					StoreDesignDocument.class);
		});
		Instant now = Instant.now();
		StoreDesignDocument created = insertWithNextVersion(StoreDesignDocument.builder().storeId(store.getId())
				.state(StoreDesignDocument.PUBLISHED).config(next).uniquenessScore(current.getUniquenessScore())
				.publishedAt(now).publishedBy(userId).note(note).build());
		mongo.updateMulti(Query.query(Criteria.where("storeId").is(store.getId()).and("state")
				.is(StoreDesignDocument.PUBLISHED).and("_id").ne(new ObjectId(created.getId()))),
				new Update().set("state", StoreDesignDocument.ARCHIVED), StoreDesignDocument.class);
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(store.getId()))),
				new Update().set("publishedDesignVersion", created.getVersion()).currentDate("updatedAt"),
				StoreDocument.class);
		audit.logStore(userId, store.getId(), created.getId(), AuditAction.DESIGN_PUBLISHED, ip, agent);
		return new PublishResult(created.getVersion(), created.getUniquenessScore(), now);
	}

	private static void applyContent(DesignConfig.Content target, DesignConfig.Content patch) {
		if (patch.getHeroTitle() != null) {
			target.setHeroTitle(patch.getHeroTitle());
		}
		if (patch.getHeroSubtitle() != null) {
			target.setHeroSubtitle(patch.getHeroSubtitle());
		}
		if (patch.getHeroCta() != null) {
			target.setHeroCta(patch.getHeroCta());
		}
		if (patch.getAnnouncement() != null) {
			target.setAnnouncement(patch.getAnnouncement());
		}
	}

	// ------------------------------------------------------------------ E-07 / Q-08

	/** A one-hour signed link that lets the public storefront render one unpublished version. */
	public PreviewToken previewToken(StoreDocument store, Integer version, String designId) {
		StoreDesignDocument target;
		if (designId != null && ObjectId.isValid(designId)) {
			target = designs.findById(designId).filter(d -> store.getId().equals(d.getStoreId()))
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
							"That design does not exist"));
		} else if (version != null) {
			target = designs.findByStoreIdAndVersion(store.getId(), version)
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
							"That version does not exist"));
		} else {
			target = findDraft(store.getId()).orElseGet(() -> designs.findByStoreIdAndVersion(store.getId(),
					store.getPublishedDesignVersion() == null ? -1 : store.getPublishedDesignVersion())
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
							"Nothing to preview")));
		}
		Instant expires = Instant.now().plusSeconds(PREVIEW_TTL_SECONDS);
		String token = secrets.sign(PREVIEW_LABEL, store.getId() + ":" + target.getVersion() + ":"
				+ expires.getEpochSecond());
		String base = app.getFrontendBaseUrl().replaceAll("/+$", "");
		return new PreviewToken(token, base + "/site/" + store.getId() + "?preview=" + token, expires);
	}

	/** The design a valid preview token of {@code storeId} points at, or empty. */
	public Optional<DesignConfig> previewDesign(String storeId, String token) {
		String payload = secrets.verify(PREVIEW_LABEL, token);
		if (payload == null) {
			return Optional.empty();
		}
		String[] parts = payload.split(":");
		if (parts.length != 3 || !parts[0].equals(storeId)) {
			return Optional.empty();
		}
		try {
			if (Long.parseLong(parts[2]) < Instant.now().getEpochSecond()) {
				return Optional.empty();
			}
			return designs.findByStoreIdAndVersion(storeId, Integer.parseInt(parts[1]))
					.map(StoreDesignDocument::getConfig);
		} catch (NumberFormatException ex) {
			return Optional.empty();
		}
	}

	// ------------------------------------------------------------------ helpers

	private void requireValid(DesignConfig config) {
		DesignValidator.Result result = validator.validate(config);
		if (!result.valid()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					result.errors().get(0).field() + ": " + result.errors().get(0).message(), result.errors());
		}
	}

	private Optional<StoreDesignDocument> findDraft(String storeId) {
		return Optional.ofNullable(mongo.findOne(Query.query(Criteria.where("storeId").is(storeId).and("state")
				.is(StoreDesignDocument.DRAFT)), StoreDesignDocument.class));
	}

	private StoreDesignDocument insertDraft(String storeId, DesignConfig config, String userId) {
		try {
			return insertWithNextVersion(StoreDesignDocument.builder().storeId(storeId)
					.state(StoreDesignDocument.DRAFT).config(config).revision(1).updatedAt(Instant.now())
					.updatedBy(userId).build());
		} catch (DuplicateKeyException ex) {
			throw stale();
		}
	}

	/** Version numbers only grow; a concurrent insert that takes the same number retries with the next one. */
	private StoreDesignDocument insertWithNextVersion(StoreDesignDocument doc) {
		List<RuntimeException> failures = new ArrayList<>();
		for (int attempt = 0; attempt < 4; attempt++) {
			StoreDesignDocument latest = mongo.findOne(Query.query(Criteria.where("storeId").is(doc.getStoreId()))
					.with(Sort.by(Sort.Direction.DESC, "version")).limit(1), StoreDesignDocument.class);
			doc.setId(null);
			doc.setVersion(latest == null ? 1 : latest.getVersion() + 1);
			try {
				return designs.insert(doc);
			} catch (DuplicateKeyException ex) {
				failures.add(ex);
				if (StoreDesignDocument.DRAFT.equals(doc.getState()) && findDraft(doc.getStoreId()).isPresent()) {
					throw ex;
				}
			}
		}
		throw failures.get(failures.size() - 1);
	}

	private static ApiException stale() {
		return new ApiException(HttpStatus.CONFLICT, ErrorCode.STALE_VERSION,
				"The design changed somewhere else, reload to continue");
	}
}
