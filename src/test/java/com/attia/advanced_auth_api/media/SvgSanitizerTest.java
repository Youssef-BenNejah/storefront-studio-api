package com.attia.advanced_auth_api.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.exception.ApiException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SvgSanitizerTest {
	private final SvgSanitizer sanitizer = new SvgSanitizer();

	private String clean(String svg) {
		return new String(sanitizer.sanitize(svg.getBytes(StandardCharsets.UTF_8)).data(), StandardCharsets.UTF_8);
	}

	@Test
	void removesScriptsHandlersAndExternalReferences() {
		String out = clean("<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' "
				+ "width='10' height='20' onload='x()'><script>alert(1)</script><foreignObject><div/></foreignObject>"
				+ "<image xlink:href='https://evil.example/x.png'/><use href='#a'/>"
				+ "<rect style='fill:url(https://evil.example/f)' onclick='y()'/><circle r='1' fill='red'/></svg>");
		assertThat(out).doesNotContain("script", "foreignObject", "onload", "onclick", "evil.example")
				.contains("<circle", "href=\"#a\"");
	}

	@Test
	void readsTheSizeFromWidthHeightOrViewBox() {
		assertThat(sanitizer.sanitize("<svg xmlns='http://www.w3.org/2000/svg' width='40px' height='30'/>"
				.getBytes(StandardCharsets.UTF_8))).extracting(SvgSanitizer.Clean::width, SvgSanitizer.Clean::height)
				.containsExactly(40, 30);
		assertThat(sanitizer.sanitize("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 120 60'/>"
				.getBytes(StandardCharsets.UTF_8))).extracting(SvgSanitizer.Clean::width, SvgSanitizer.Clean::height)
				.containsExactly(120, 60);
	}

	@Test
	void refusesDoctypesAndNonSvgRoots() {
		assertThatThrownBy(() -> clean("<!DOCTYPE svg [<!ENTITY a 'b'>]><svg xmlns='http://www.w3.org/2000/svg'/>"))
				.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> clean("<html><body/></html>")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> clean("not xml at all <svg")).isInstanceOf(ApiException.class);
	}
}
