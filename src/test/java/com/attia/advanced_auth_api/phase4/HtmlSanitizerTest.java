package com.attia.advanced_auth_api.phase4;

import static org.assertj.core.api.Assertions.assertThat;

import com.attia.advanced_auth_api.settings.HtmlSanitizer;
import org.junit.jupiter.api.Test;

class HtmlSanitizerTest {
	private final HtmlSanitizer sanitizer = new HtmlSanitizer();

	@Test
	void keepsSimpleFormattingAndSafeLinks() {
		String out = sanitizer.clean("<h2>Title</h2><p>Hi <strong>you</strong></p><a href=\"mailto:a@b.co\">mail</a>");
		assertThat(out).contains("<h2>Title</h2>").contains("<strong>you</strong>").contains("mailto:a@b.co")
				.contains("rel=\"nofollow noopener noreferrer\"");
	}

	@Test
	void removesEverythingExecutable() {
		String out = sanitizer.clean("<script>x()</script><style>*{}</style><iframe src=a></iframe>"
				+ "<a href=\"javascript:x()\">j</a><a href=\"data:text/html,x\">d</a><p style=\"a:b\" onload=\"x\">t</p>"
				+ "<form action=x><input></form><svg onload=x></svg>");
		assertThat(out).doesNotContain("script").doesNotContain("style").doesNotContain("iframe")
				.doesNotContain("javascript:").doesNotContain("data:").doesNotContain("onload").doesNotContain("form")
				.doesNotContain("svg").contains("t");
	}

	@Test
	void blankInputBecomesEmpty() {
		assertThat(sanitizer.clean(null)).isEmpty();
		assertThat(sanitizer.clean("   ")).isEmpty();
	}
}
