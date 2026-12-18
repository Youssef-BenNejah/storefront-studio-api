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

	public MediaService(MediaAssetRepository assets, MediaStorage storage, ImageProcessor processor,
			MediaProperties properties, RateLimitService rateLimit, UrlGuard urlGuard,
			RemoteImageFetcher fetcher, MongoTemplate mongo, AuditService audit) {
		this.assets = assets;
		this.storage = storage;
		this.processor = processor;
		this.properties = properties;
		this.rateLimit = rateLimit;
		this.urlGuard = urlGuard;
		this.fetcher = fetcher;
		this.mongo = mongo;
		this.audit = audit;
	}

	public MediaView upload(String storeId, String userId, byte[] bytes, String declaredType, String filename,
			String kind, String alt, boolean cropSquare, String ip, String agent) {
		OptionalLong wait = rateLimit.tryConsume(UPLOAD_LIMIT, userId);
		if (wait.isPresent()) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
					"Too many uploads, try again later", wait.getAsLong());
		}
		return store(storeId, userId, bytes, declaredType, filename, kind, alt, cropSquare, ip, agent);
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
		return store(storeId, userId, fetched.data(), fetched.contentType(), name, kind, alt, false, ip, agent);
	}

	private MediaView store(String storeId, String userId, byte[] bytes, String declaredType, String filename,
			String kind, String alt, boolean cropSquare, String ip, String agent) {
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
		String id = new ObjectId().toHexString();
		String prefix = storeId + "/" + id + "/";
		put(prefix, "orig", processed.original());
		put(prefix, "sm", processed.sm());
		put(prefix, "md", processed.md());
		put(prefix, "lg", processed.lg());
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
				.createdBy(userId)
				.build());
		audit.logStore(userId, storeId, id, AuditAction.MEDIA_UPLOADED, ip, agent);
		return view(saved);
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

	public MediaView view(MediaAssetDocument a) {
		return new MediaView(a.getId(), a.getStoreId(), a.getKind(), a.getName(), absolute(a.getUrl()),
				a.getWidth(), a.getHeight(), a.getBytes(), a.getMime(),
				new Variants(absolute(a.getSm()), absolute(a.getMd()), absolute(a.getLg())), a.getAlt(),
				a.getCreatedAt());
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
