package com.attia.advanced_auth_api.settings;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

/**
 * Static page content is merchant-written HTML that the storefront renders. Only simple text formatting and
 * http(s)/mailto links survive; scripts, styles, event handlers, images, forms and {@code javascript:} links are
 * removed. Links get {@code rel="nofollow noopener noreferrer"}.
 */
@Component
public class HtmlSanitizer {
	private static final Safelist LIST = Safelist.basic()
			.addTags("h1", "h2", "h3", "h4", "hr", "table", "thead", "tbody", "tr", "th", "td")
			.removeProtocols("a", "href", "ftp")
			.addEnforcedAttribute("a", "rel", "nofollow noopener noreferrer");

	public String clean(String html) {
		if (html == null || html.isBlank()) {
			return "";
		}
		Document.OutputSettings settings = new Document.OutputSettings().prettyPrint(false);
		return Jsoup.clean(html, "", LIST, settings).trim();
	}
}
