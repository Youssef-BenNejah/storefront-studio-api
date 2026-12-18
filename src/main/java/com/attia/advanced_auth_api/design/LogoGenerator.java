package com.attia.advanced_auth_api.design;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Port of {@code monogramLogo} / {@code logoForName}: the generated SVG logo as a data URL. */
public final class LogoGenerator {
	private LogoGenerator() {
	}

	private static String esc(String value) {
		return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
				.replace("'", "&apos;");
	}

	/** Same output as JavaScript's {@code encodeURIComponent}. */
	static String encodeUriComponent(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("%21", "!")
				.replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~");
	}

	public static String monogram(String text, String shape, String primary, String contrast) {
		String upper = text.length() > 3 ? text.substring(0, 3) : text;
		String safe = esc(upper.toUpperCase(Locale.ROOT));
		String shapeSvg = switch (shape) {
			case "square" -> "<rect x=\"7\" y=\"7\" width=\"106\" height=\"106\" rx=\"24\" fill=\"" + primary + "\"/>";
			case "hexagon" -> "<path d=\"M60 4 108 32v56l-48 28-48-28V32Z\" fill=\"" + primary + "\"/>";
			case "shield" -> "<path d=\"M60 5 108 22v42q0 38-48 52Q12 102 12 64V22Z\" fill=\"" + primary + "\"/>";
			case "arch" -> "<path d=\"M8 112V58Q8 5 60 5t52 53v54Z\" fill=\"" + primary + "\"/>";
			default -> "<circle cx=\"60\" cy=\"60\" r=\"54\" fill=\"" + primary + "\"/>";
		};
		String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 120 120\">" + shapeSvg
				+ "<text x=\"60\" y=\"72\" text-anchor=\"middle\" font-family=\"Georgia,serif\" font-weight=\"700\" "
				+ "font-size=\"" + (safe.length() > 2 ? 34 : 44) + "\" fill=\"" + contrast + "\">" + safe
				+ "</text></svg>";
		return "data:image/svg+xml," + encodeUriComponent(svg);
	}

	/** Monogram that matches a store's name and palette (initials of the first two words). */
	public static String forName(String name, DesignConfig design) {
		StringBuilder initials = new StringBuilder();
		int words = 0;
		for (String word : name.replaceAll("[^\\p{L}\\p{N} ]", "").split(" ")) {
			if (!word.isEmpty() && words < 2) {
				initials.append(word.charAt(0));
				words++;
			}
		}
		String text = initials.length() == 0 ? "S" : initials.toString().toUpperCase(Locale.ROOT);
		return monogram(text, "circle", design.getPalette().getPrimary(), design.getPalette().getPrimaryContrast());
	}
}
