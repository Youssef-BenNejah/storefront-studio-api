package com.attia.advanced_auth_api.reference;

import com.attia.advanced_auth_api.design.PaletteTokens;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

/** Typed views over the JSON resources in {@code classpath:reference/}. */
public final class ReferenceModels {
	private ReferenceModels() {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record Palette(String id, String name, String mood, PaletteTokens tokens) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record FontPair(String id, String name, String heading, String body, boolean arabic, boolean display) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record SeedProduct(Map<String, String> name, double price) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record SeedHero(Map<String, String> title, Map<String, String> subtitle, Map<String, String> cta,
			Map<String, String> announcement) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record CatalogSeed(Map<String, String> label, List<Map<String, String>> categories,
			List<SeedProduct> products, Map<String, String> detail, SeedHero hero) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record RealItem(String title, String description, double price, double rating, String brand,
			List<String> images) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record RealGroup(String id, Map<String, String> name, List<RealItem> items) {
	}
}
