package com.attia.advanced_auth_api.settings;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The seven static pages every store has (R-04 … R-06). The id is the lower-case key, the name the footer label. */
public final class StaticPages {
	/** Footer order of a new store. */
	public static final List<String> IDS = List.of("about", "contact", "shipping", "returns", "privacy", "terms",
			"faq");
	private static final Map<String, String> NAMES = Map.of("about", "About", "contact", "Contact", "shipping",
			"Shipping", "returns", "Returns", "privacy", "Privacy", "terms", "Terms", "faq", "FAQ");

	private StaticPages() {
	}

	/** The label kept in {@code settings.pages}. */
	public static String name(String id) {
		return NAMES.get(id);
	}

	public static String defaultTitle(String id) {
		String key = id == null ? "" : id.toLowerCase(Locale.ROOT);
		return NAMES.getOrDefault(key, key.isEmpty() ? key : Character.toUpperCase(key.charAt(0)) + key.substring(1));
	}
}
