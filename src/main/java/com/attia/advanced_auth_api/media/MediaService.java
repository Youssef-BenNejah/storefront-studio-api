package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.config.RateLimitRule;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.media.ImageProcessor.Encoded;
import com.attia.advanced_auth_api.media.ImageProcessor.Processed;
import com.attia.advanced_auth_api.media.MediaDtos.MediaView;
import com.attia.advanced_auth_api.media.MediaDtos.Variants;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.RateLimitService;
import com.attia.advanced_auth_api.util.AppSecrets;
import java.net.URI;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalLong;
import java.util.regex.Pattern;
import org.bson.types.ObjectId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** J-01, J-04, J-06, J-07, J-08: the store's image library. */
@Service
public class MediaService {
	public static final List<String> KINDS = List.of("logo", "product", "category", "hero", "other");
	private static final RateLimitRule UPLOAD_LIMIT = new RateLimitRule("media-upload", "/api/v1/media", 30,
			Duration.ofMinutes(10), false);

	private final MediaAssetRepository assets;
	private final MediaStorage storage;
	private final ImageProcessor processor;
	private final MediaProperties properties;
	private final RateLimitService rateLimit;
	private final UrlGuard urlGuard;
	private final RemoteImageFetcher fetcher;
	private final MongoTemplate mongo;
	private final AuditService audit;
	private final AppSecrets secrets;

	public MediaService(MediaAssetRepository assets, MediaStorage storage, ImageProcessor processor,
			MediaProperties properties, RateLimitService rateLimit, UrlGuard urlGuard,
			RemoteImageFetcher fetcher, MongoTemplate mongo, AuditService audit, AppSecrets secrets) {
		this.assets = assets;
		this.storage = storage;
		this.processor = processor;
		this.properties = properties;
		this.rateLimit = rateLimit;
		this.urlGuard = urlGuard;
		this.fetcher = fetcher;
		this.mongo = mongo;
		this.audit = audit;
		this.secrets = secrets;
	}

	public MediaView upload(String storeId, String userId, byte[] bytes, String declaredType, String filename,
			String kind, String alt, boolean cropSquare, String ip, String agent) {
		OptionalLong wait = rateLimit.tryConsume(UPLOAD_LIMIT, userId);
		if (wait.isPresent()) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
					"Too many uploads, try again later", wait.getAsLong());
		}
		return store(storeId, userId, bytes, declaredType, filename, kind, alt, cropSquare, ip, agent, null);
	}

	public MediaView importUrl(String storeId, String userId, String url, String kind, String alt, String ip,
			String agent) {
		URI uri = urlGuard.check(url);
		OptionalLong wait = rateLimit.tryConsume(UPLOAD_LIMIT, userId);
		if (wait.isPresent()) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
					"Too many uploads, try again later", wait.getAsLong());
		}
		RemoteImageFetcher.Fetched fetched = fetcher.fetch(uri, properties.getMaxBytes());
		String name = uri.getPath() == null ? "remote" : uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1);
		return store(storeId, userId, fetched.data(), fetched.contentType(), name, kind, alt, false, ip, agent, null);
	}

	private MediaView store(String storeId, String userId, byte[] bytes, String declaredType, String filename,
			String kind, String alt, boolean cropSquare, String ip, String agent, String presetId) {
		String safeKind = kind == null || kind.isBlank() ? "other" : kind.trim().toLowerCase();
		if (!KINDS.contains(safeKind)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"kind must be one of " + String.join(", ", KINDS));
		}
		if (bytes == null || bytes.length == 0) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "The file is empty");
		}
		if (bytes.length > properties.getMaxBytes()) {
			throw tooLarge();
		}
		Processed processed = processor.process(bytes, declaredType, cropSquare);
		String id = presetId != null ? presetId : new ObjectId().toHexString();
		String prefix = storeId + "/" + id + "/";
		put(prefix, "orig", processed.original());
		put(prefix, "sm", processed.sm());
		put(prefix, "md", processed.md());
		put(prefix, "lg", processed.lg());
		List<MediaAssetDocument.Variant> variants = new java.util.ArrayList<>();
		for (Encoded v : processed.variants()) {
			put(prefix, "w" + v.width(), v);
			variants.add(new MediaAssetDocument.Variant(v.width(), v.height(), path(prefix, "w" + v.width(), v),
					v.data().length));
		}
		MediaAssetDocument saved = assets.save(MediaAssetDocument.builder()
				.id(id)
				.storeId(storeId)
				.kind(safeKind)
				.name(cleanName(filename))
				.mime(processed.original().mime())
				.bytes(processed.original().data().length)
				.width(processed.original().width())
				.height(processed.original().height())
				.sha256(sha256(processed.original().data()))
				.alt(alt == null ? null : alt.trim().substring(0, Math.min(alt.trim().length(), 200)))
				.url(path(prefix, "lg", processed.lg()))
				.sm(path(prefix, "sm", processed.sm()))
				.md(path(prefix, "md", processed.md()))
				.lg(path(prefix, "lg", processed.lg()))
				.variants(variants)
				.placeholder(processed.placeholder())
				.dominant(processed.dominant())
				.createdBy(userId)
				.build());
		audit.logStore(userId, storeId, id, AuditAction.MEDIA_UPLOADED, ip, agent);
		return view(saved);
	}


	// ------------------------------------------------------------------ J-02 / J-03 / J-05

	private static final String UPLOAD_LABEL = "media-upload";
	private static final List<String> UPLOAD_TYPES = List.of("image/png", "image/jpeg", "image/webp",
			"image/svg+xml", "image/gif");

	public record Presigned(String assetId, String uploadUrl, String method, java.util.Map<String, String> headers,
			java.time.Instant expiresAt) {
	}

	/** J-02: a short-lived signed PUT url. Bytes go to {@code pending/} until J-03 confirms them. */
	public Presigned presign(String storeId, String userId, String filename, String mime, long bytes, String kind) {
		if (mime == null || !UPLOAD_TYPES.contains(mime)) {
			throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA,
					"mime must be one of " + String.join(", ", UPLOAD_TYPES));
		}
		if (bytes <= 0 || bytes > properties.getMaxBytes()) {
			throw tooLarge();
		}
		String safeKind = kind == null || kind.isBlank() ? "other" : kind.trim().toLowerCase();
		if (!KINDS.contains(safeKind)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"kind must be one of " + String.join(", ", KINDS));
		}
		String id = new ObjectId().toHexString();
		storage.put("pending/" + storeId + "/" + id + "/meta", (safeKind + "\n" + mime + "\n" + userId + "\n"
				+ cleanName(filename)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		java.time.Instant expires = java.time.Instant.now().plusSeconds(15 * 60);
		String token = secrets.sign(UPLOAD_LABEL, storeId + ":" + id + ":" + expires.getEpochSecond() + ":" + bytes);
		return new Presigned(id, properties.getBaseUrl() + "/api/v1/media/uploads/" + id + "?token=" + token,
				"PUT", java.util.Map.of("Content-Type", mime), expires);
	}

	/** The PUT target of the signed url (no sign-in: the signature is the credential). */
	public void acceptUpload(String assetId, String token, byte[] body) {
		String payload = token == null ? null : secrets.verify(UPLOAD_LABEL, token);
		String[] parts = payload == null ? new String[0] : payload.split(":");
		if (parts.length != 4 || !parts[1].equals(assetId) || Long.parseLong(parts[2]) < java.time.Instant.now()
				.getEpochSecond()) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "The upload link is invalid or expired");
		}
		if (storage.get("pending/" + parts[0] + "/" + assetId + "/meta").isEmpty()) {
			throw notFound();
		}
		if (body == null || body.length == 0 || body.length > Long.parseLong(parts[3])
				|| body.length > properties.getMaxBytes()) {
			throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE,
					"The upload is empty or larger than announced");
		}
		storage.put("pending/" + parts[0] + "/" + assetId + "/data", body);
	}

	/** J-03: validates, re-encodes and publishes the uploaded bytes under the id that J-02 returned. */
	public MediaView confirm(String assetId, String storeId, String userId, String alt, String ip, String agent) {
		if (assets.existsById(assetId)) {
			return view(find(assetId));
		}
		String base = "pending/" + storeId + "/" + assetId + "/";
		byte[] meta = storage.get(base + "meta").orElseThrow(MediaService::notFound);
		String[] m = new String(meta, java.nio.charset.StandardCharsets.UTF_8).split("\n", 4);
		if (m.length < 4 || !m[2].equals(userId)) {
			throw notFound();
		}
		byte[] data = storage.get(base + "data").orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
				ErrorCode.CONFLICT, "Nothing was uploaded to the signed url yet"));
		MediaView view = store(storeId, userId, data, m[1], m[3], m[0], alt, false, ip, agent, assetId);
		storage.deletePrefix(base);
		return view;
	}

	/** J-05: metadata is public only while the asset belongs to a live store. */
	public MediaView publicView(String assetId) {
		MediaAssetDocument asset = find(assetId);
		boolean live = mongo.exists(new Query(Criteria.where("_id").is(new ObjectId(asset.getStoreId()))
				.and("status").is("live")), "stores");
		if (!live) {
			throw notFound();
		}
		return view(asset);
	}

	public Page<MediaView> list(String storeId, String kind, String q, Pageable pageable) {
		Query query = new Query(Criteria.where("storeId").is(storeId));
		if (kind != null && !kind.isBlank()) {
			query.addCriteria(Criteria.where("kind").is(kind.trim().toLowerCase()));
		}
		if (q != null && !q.isBlank()) {
			Pattern pattern = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
			query.addCriteria(new Criteria().orOperator(Criteria.where("name").regex(pattern),
					Criteria.where("alt").regex(pattern)));
		}
		long total = mongo.count(query, MediaAssetDocument.class);
		PageRequest paged = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
				Sort.by(Sort.Direction.DESC, "createdAt", "id"));
		List<MediaAssetDocument> rows = mongo.find(Query.of(query).with(paged), MediaAssetDocument.class);
		return PageableExecutionUtils.getPage(rows.stream().map(this::view).toList(), pageable, () -> total);
	}

	/** The asset by id, or 404 (also for an id that is not an ObjectId). */
	public MediaAssetDocument find(String assetId) {
		if (assetId == null || !ObjectId.isValid(assetId)) {
			throw notFound();
		}
		return assets.findById(assetId).orElseThrow(MediaService::notFound);
	}

	public MediaView updateAlt(MediaAssetDocument asset, String alt) {
		String clean = alt == null ? null : alt.trim();
		if (clean != null && clean.length() > 200) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "alt: at most 200 characters");
		}
		asset.setAlt(clean);
		return view(assets.save(asset));
	}

	public void delete(MediaAssetDocument asset, boolean force, String userId, String ip, String agent) {
		Query inProducts = new Query(Criteria.where("storeId").is(asset.getStoreId()).and("deletedAt").is(null)
				.and("images.assetId").is(asset.getId()));
		Query inCategories = new Query(Criteria.where("storeId").is(asset.getStoreId()).and("imageAssetId")
				.is(asset.getId()));
		boolean used = mongo.exists(inProducts, "products") || mongo.exists(inCategories, "categories");
		if (used && !force) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ASSET_IN_USE,
					"This image is used by a product or category; remove it there or retry with ?force=true");
		}
		if (used) {
			mongo.updateMulti(new Query(Criteria.where("storeId").is(asset.getStoreId())), new Update()
					.pull("images", new org.bson.Document("assetId", asset.getId())), "products");
			mongo.updateMulti(inCategories, new Update().unset("imageAssetId"), "categories");
		}
		storage.deletePrefix(asset.getStoreId() + "/" + asset.getId());
		assets.delete(asset);
		audit.logStore(userId, asset.getStoreId(), asset.getId(), AuditAction.MEDIA_DELETED, ip, agent);
	}

	/** An absolute url for a stored relative path ({@code /media/...}); other urls are returned unchanged. */
	public String absolute(String url) {
		return url != null && url.startsWith("/media/") ? properties.getBaseUrl() + url : url;
	}

	/** The widths a {@code srcset} can offer, absolute URLs, smallest first. */
	public List<MediaDtos.Size> sizes(MediaAssetDocument a) {
		if (a.getVariants() == null) {
			return List.of();
		}
		return a.getVariants().stream().map(v -> new MediaDtos.Size(v.getW(), v.getH(), absolute(v.getUrl())))
				.toList();
	}

	public MediaView view(MediaAssetDocument a) {
		return new MediaView(a.getId(), a.getStoreId(), a.getKind(), a.getName(), absolute(a.getUrl()),
				a.getWidth(), a.getHeight(), a.getBytes(), a.getMime(),
				new Variants(absolute(a.getSm()), absolute(a.getMd()), absolute(a.getLg())), a.getAlt(),
				a.getCreatedAt(), sizes(a), a.getPlaceholder(), a.getDominant());
	}

	private void put(String prefix, String name, Encoded file) {
		storage.put(prefix + name + "." + file.ext(), file.data());
	}

	private static String path(String prefix, String name, Encoded file) {
		return "/media/" + prefix + name + "." + file.ext();
	}

	private static String cleanName(String filename) {
		if (filename == null || filename.isBlank()) {
			return "image";
		}
		String base = filename.replace('\\', '/');
		base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_");
		return base.substring(0, Math.min(base.length(), 120));
	}

	private static String sha256(byte[] data) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
		} catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static ApiException tooLarge() {
		return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE,
				"The file is larger than 5 MB");
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Image not found");
	}
}
