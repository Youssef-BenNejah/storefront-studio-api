package com.attia.advanced_auth_api.reference;

import com.attia.advanced_auth_api.admin.ReferenceOverrideDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * V-10: admin changes to the reference lists (palettes, font pairs, business types, registrars) are kept in
 * {@code reference_overrides} and merged into the static JSON when it is served. The ETag covers the overrides, so
 * clients and caches notice a change at once.
 */
@Component
public class ReferenceOverrides {
	public static final Set<String> LISTS = Set.of("palettes", "font-pairs", "business-types", "registrars");

	private final MongoTemplate mongo;
	private final ReferenceData reference;
	private final ObjectMapper mapper = new ObjectMapper();

	public ReferenceOverrides(MongoTemplate mongo, ReferenceData reference) {
		this.mongo = mongo;
		this.reference = reference;
	}

	public void requireList(String list) {
		if (!LISTS.contains(list)) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Unknown or fixed list: " + list);
		}
	}

	private List<ReferenceOverrideDocument> of(String list) {
		return mongo.find(Query.query(Criteria.where("list").is(list)), ReferenceOverrideDocument.class);
	}

	public ReferenceOverrideDocument save(String list, String itemId, Map<String, Object> value, boolean removed,
			String adminId) {
		Query key = Query.query(Criteria.where("list").is(list).and("itemId").is(itemId));
		ReferenceOverrideDocument doc = mongo.findOne(key, ReferenceOverrideDocument.class);
		if (doc == null) {
			doc = new ReferenceOverrideDocument();
			doc.setList(list);
			doc.setItemId(itemId);
		}
		doc.setValue(value);
		doc.setRemoved(removed);
		doc.setChangedBy(adminId);
		doc.setChangedAt(Instant.now());
		return mongo.save(doc);
	}

	public void delete(String list, String itemId) {
		mongo.remove(Query.query(Criteria.where("list").is(list).and("itemId").is(itemId)),
				ReferenceOverrideDocument.class);
	}

	/** The served document: the static list with the overrides applied. */
	public JsonNode document(String name) {
		JsonNode base = reference.document(name);
		if (!LISTS.contains(name) || !base.isArray()) {
			return base;
		}
		List<ReferenceOverrideDocument> list = of(name);
		if (list.isEmpty()) {
			return base;
		}
		ArrayNode out = mapper.createArrayNode();
		base.forEach(item -> {
			String id = item.path("id").asText();
			ReferenceOverrideDocument o = list.stream().filter(x -> x.getItemId().equals(id)).findFirst()
					.orElse(null);
			if (o == null) {
				out.add(item);
			} else if (!o.isRemoved()) {
				out.add(mapper.valueToTree(o.getValue()));
			}
		});
		for (ReferenceOverrideDocument o : list) {
			boolean exists = false;
			for (JsonNode item : base) {
				exists |= item.path("id").asText().equals(o.getItemId());
			}
			if (!exists && !o.isRemoved()) {
				out.add((ObjectNode) mapper.valueToTree(o.getValue()));
			}
		}
		return out;
	}

	public String etag(String name) {
		List<ReferenceOverrideDocument> list = LISTS.contains(name) ? of(name) : List.of();
		if (list.isEmpty()) {
			return reference.etag(name);
		}
		try {
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			sha.update(reference.etag(name).getBytes());
			list.stream().sorted((a, b) -> a.getItemId().compareTo(b.getItemId())).forEach(o -> {
				sha.update((o.getItemId() + o.isRemoved() + o.getValue() + o.getChangedAt()).getBytes());
			});
			return "\"" + HexFormat.of().formatHex(sha.digest()).substring(0, 32) + "\"";
		} catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
