package com.attia.advanced_auth_api.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.attia.advanced_auth_api.exception.ProblemSupport;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {
	private final RequestIdFilter filter = new RequestIdFilter();

	private String run(MockHttpServletRequest request, MockHttpServletResponse response, AtomicReference<String> seenInMdc)
			throws Exception {
		filter.doFilter(request, response, new MockFilterChain() {
			@Override
			public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
				seenInMdc.set(MDC.get(ProblemSupport.REQUEST_ID_MDC_KEY));
			}
		});
		return response.getHeader(RequestIdFilter.HEADER);
	}

	@Test
	void echoesAValidIncomingId_andPutsItInTheMdc() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ping");
		request.addHeader("X-Request-Id", "req-123.abc_DEF");
		AtomicReference<String> mdc = new AtomicReference<>();

		String echoed = run(request, new MockHttpServletResponse(), mdc);

		assertThat(echoed).isEqualTo("req-123.abc_DEF");
		assertThat(mdc.get()).isEqualTo("req-123.abc_DEF");
		assertThat(MDC.get(ProblemSupport.REQUEST_ID_MDC_KEY)).as("MDC is cleaned up").isNull();
	}

	@Test
	void generatesAnIdWhenMissing() throws Exception {
		AtomicReference<String> mdc = new AtomicReference<>();

		String generated = run(new MockHttpServletRequest("GET", "/x"), new MockHttpServletResponse(), mdc);

		assertThat(generated).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
		assertThat(mdc.get()).isEqualTo(generated);
	}

	@Test
	void replacesAnUnsafeIncomingId_soItCannotInjectIntoLogs() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
		request.addHeader("X-Request-Id", "bad id\nINFO forged");

		String echoed = run(request, new MockHttpServletResponse(), new AtomicReference<>());

		assertThat(echoed).doesNotContain("forged").doesNotContain("\n");
	}

	@Test
	void rejectsOverlongIds() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
		request.addHeader("X-Request-Id", "a".repeat(65));

		String echoed = run(request, new MockHttpServletResponse(), new AtomicReference<>());

		assertThat(echoed).hasSize(36);
	}
}
