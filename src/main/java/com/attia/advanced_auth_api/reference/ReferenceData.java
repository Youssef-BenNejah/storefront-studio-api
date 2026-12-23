package com.attia.advanced_auth_api.reference;

import com.attia.advanced_auth_api.reference.ReferenceModels.CatalogSeed;
import com.attia.advanced_auth_api.reference.ReferenceModels.FontPair;
import com.attia.advanced_auth_api.reference.ReferenceModels.Palette;
import com.attia.advanced_auth_api.reference.ReferenceModels.RealGroup;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Loads the static reference data (palettes, fonts, business types, catalog seeds, …) once at start-up. The JSON
 * files are generated from the frontend constants by {@code scripts/export-reference-data.ts}.
 */
@Component
public class ReferenceData {
	public static final List<String> BUSINESS_TYPE_ORDER = List.of("fashion", "perfume-beauty", "electronics",
			"food-grocery", "home-decor", "jewelry", "sports", "books-stationery", "kids-toys", "general");
	public static final Set<String> LANGUAGES = Set.of("en", "fr", "ar");
	public static final List<String> CURRENCIES = List.of("TND", "EUR", "USD", "MAD", "DZD", "AED", "SAR");
	public static final String CASH_ON_DELIVERY = "Cash on delivery";
	/** Methods a store can take today: no online payment yet. Mirrors {@code enabled} in payment-methods.json. */
	public static final List<String> ENABLED_PAYMENT_METHODS = List.of(CASH_ON_DELIVERY);

	private final ObjectMapper mapper = new ObjectMapper()
			.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
	private final Map<String, JsonNode> documents = new LinkedHashMap<>();
	private final Map<String, String> etags = new LinkedHashMap<>();
	private final List<Palette> palettes;
	private final List<FontPair> fontPairs;
	private final Map<String, CatalogSeed> catalogSeeds;
	private final Map<String, List<RealGroup>> realCatalog;
	private final List<String> blockedDomains;

	public ReferenceData() {
		for (String name : List.of("business-types", "palettes", "font-pairs", "style-presets", "design-options",
				"sections", "currencies", "countries", "registrars", "payment-methods", "static-pages",
				"blocked-domains")) {
			load(name);
		}
		this.palettes = convert("palettes", new TypeReference<List<Palette>>() { });
		this.fontPairs = convert("font-pairs", new TypeReference<List<FontPair>>() { });
		this.blockedDomains = convert("blocked-domains", new TypeReference<List<String>>() { });
		this.catalogSeeds = read("catalog-seeds", new TypeReference<Map<String, CatalogSeed>>() { });
		this.realCatalog = read("real-catalog", new TypeReference<Map<String, List<RealGroup>>>() { });
	}

	private void load(String name) {
		try (InputStream in = new ClassPathResource("reference/" + name + ".json").getInputStream()) {
			byte[] bytes = in.readAllBytes();
			documents.put(name, mapper.readTree(bytes));
			etags.put(name, "\"" + HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0, 32) + "\"");
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		} catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private <T> T read(String name, TypeReference<T> type) {
		try (InputStream in = new ClassPathResource("reference/" + name + ".json").getInputStream()) {
			return mapper.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), type);
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private <T> T convert(String name, TypeReference<T> type) {
		return mapper.convertValue(documents.get(name), type);
	}

	public JsonNode document(String name) {
		return documents.get(name);
	}

	public String etag(String name) {
		return etags.get(name);
	}

	public List<Palette> palettes() {
		return palettes;
	}

	public Palette palette(String id) {
		return palettes.stream().filter(p -> p.id().equals(id)).findFirst().orElse(palettes.get(0));
	}

	public List<FontPair> fontPairs() {
		return fontPairs;
	}

	public Map<String, CatalogSeed> catalogSeeds() {
		return catalogSeeds;
	}

	public Map<String, List<RealGroup>> realCatalog() {
		return realCatalog;
	}

	public List<String> blockedDomains() {
		return blockedDomains;
	}

	/** What a store really accepts: its configured methods that are enabled, or cash on delivery when none is. */
	public static List<String> acceptedPayments(List<String> configured) {
		List<String> accepted = configured == null ? List.of()
				: configured.stream().filter(ENABLED_PAYMENT_METHODS::contains).toList();
		return accepted.isEmpty() ? List.of(CASH_ON_DELIVERY) : accepted;
	}

	public boolean isBusinessType(String id) {
		return catalogSeeds.containsKey(id);
	}
}
