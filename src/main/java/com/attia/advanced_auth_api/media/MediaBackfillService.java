package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.media.ImageProcessor.Encoded;
import com.attia.advanced_auth_api.media.ImageProcessor.Processed;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * B3 backfill for images that exist already: (1) gives assets stored before responsive sizes the new widths,
 * placeholder and colour, from the original kept in storage; (2) optionally downloads product photos that are only
 * a remote URL into the store's library (through the same checks as an upload) and points the product at them.
 * Each call does at most {@code limit} items, so it is safe to call again until {@code remaining} is 0.
 */
@Service
public class MediaBackfillService {
	private static final Logger LOG = LoggerFactory.getLogger(MediaBackfillService.class);

	public record Result(int regenerated, int imported, int failed, long remaining) {
	}

	private final MediaAssetRepository assets;
	private final MediaStorage storage;
	private final ImageProcessor processor;
	private final MediaService media;
	private final MongoTemplate mongo;

	public MediaBackfillService(MediaAssetRepository assets, MediaStorage storage, ImageProcessor processor,
			MediaService media, MongoTemplate mongo) {
		this.assets = assets;
		this.storage = storage;
		this.processor = processor;
		this.media = media;
		this.mongo = mongo;
	}

	public Result run(String storeId, String userId, boolean importRemote, int limit, String ip, String agent) {
		int budget = Math.max(1, Math.min(limit, 500));
		int regenerated = 0;
		int failed = 0;
		int imported = 0;
		Criteria old = Criteria.where("storeId").is(storeId).and("variants").is(null);
		for (MediaAssetDocument asset : mongo.find(Query.query(old).limit(budget), MediaAssetDocument.class)) {
			if (regenerate(asset)) {
				regenerated++;
			} else {
				failed++;
			}
		}
		if (importRemote && regenerated + failed < budget) {
			int[] counts = importRemoteImages(storeId, userId, budget - regenerated - failed, ip, agent);
			imported = counts[0];
			failed += counts[1];
		}
		long remaining = mongo.count(Query.query(old), MediaAssetDocument.class)
				+ (importRemote ? remoteImageCount(storeId) : 0);
		return new Result(regenerated, imported, failed, remaining);
	}

	private boolean regenerate(MediaAssetDocument asset) {
		String prefix = asset.getStoreId() + "/" + asset.getId() + "/";
		String mime = asset.getMime() == null ? "" : asset.getMime();
		String ext = mime.contains("svg") ? "svg" : mime.contains("png") ? "png" : "jpg";
		try {
			if ("svg".equals(ext)) { // vectors scale on their own
				asset.setVariants(List.of());
				assets.save(asset);
				return true;
			}
			Optional<byte[]> original = storage.get(prefix + "orig." + ext);
			if (original.isEmpty()) {
				return false;
			}
			Processed processed = processor.process(original.get(), mime, false);
			put(prefix, "sm", processed.sm());
			put(prefix, "md", processed.md());
			put(prefix, "lg", processed.lg());
			List<MediaAssetDocument.Variant> variants = new ArrayList<>();
			for (Encoded v : processed.variants()) {
				put(prefix, "w" + v.width(), v);
				variants.add(new MediaAssetDocument.Variant(v.width(), v.height(),
						"/media/" + prefix + "w" + v.width() + "." + v.ext(), v.data().length));
			}
			asset.setVariants(variants);
			asset.setPlaceholder(processed.placeholder());
			asset.setDominant(processed.dominant());
			assets.save(asset);
			return true;
		} catch (RuntimeException ex) {
			LOG.warn("backfill: asset {} skipped: {}", asset.getId(), ex.toString());
			return false;
		}
	}

	private void put(String prefix, String name, Encoded file) {
		storage.put(prefix + name + "." + file.ext(), file.data());
	}

	private static Criteria remote(String storeId) {
		return Criteria.where("storeId").is(storeId).and("deletedAt").is(null).and("images").elemMatch(
				Criteria.where("assetId").is(null).and("url").regex("^https?://"));
	}

	private long remoteImageCount(String storeId) {
		return mongo.count(Query.query(remote(storeId)), ProductDocument.class);
	}

	/** @return {imported, failed} */
	private int[] importRemoteImages(String storeId, String userId, int budget, String ip, String agent) {
		int imported = 0;
		int failed = 0;
		for (ProductDocument product : mongo.find(Query.query(remote(storeId)).limit(budget), ProductDocument.class)) {
			boolean changed = false;
			for (ProductDocument.Image image : product.getImages()) {
				if (image.getAssetId() != null || image.getUrl() == null || !image.getUrl().startsWith("http")) {
					continue;
				}
				try {
					MediaDtos.MediaView view = media.importUrl(storeId, userId, image.getUrl(), "product", image.getAlt(),
							ip, agent);
					image.setAssetId(view.id());
					image.setUrl(media.find(view.id()).getUrl());
					if (image.getArt() != null) {
						image.getArt().setSrc(null);
					}
					changed = true;
					imported++;
				} catch (RuntimeException ex) {
					LOG.warn("backfill: {} not imported: {}", image.getUrl(), ex.toString());
					failed++;
				}
			}
			if (changed) {
				mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(product.getId()))),
						new Update().set("images", product.getImages()), ProductDocument.class);
			}
		}
		return new int[] { imported, failed };
	}
}
