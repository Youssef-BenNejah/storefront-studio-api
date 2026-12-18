package com.attia.advanced_auth_api.exception;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/**
 * Builds the RFC 7807 body shared by the exception handler and by servlet filters / security entry points,
 * which run outside Spring MVC and cannot use {@code @RestControllerAdvice}.
 */
public final class ProblemSupport {
	public static final String REQUEST_ID_MDC_KEY = "requestId";
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private ProblemSupport() {
	}

	public static Map<String, Object> body(int status, String code, String detail, String instance,
			List<FieldIssue> errors) {
		HttpStatus resolved = HttpStatus.resolve(status);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", "/errors/" + code.toLowerCase().replace('_', '-'));
		body.put("title", resolved == null ? "Error" : resolved.getReasonPhrase());
		body.put("status", status);
		body.put("detail", detail);
		body.put("instance", instance);
		body.put("code", code);
		body.put("errors", errors == null ? new ArrayList<>() : errors);
		String requestId = MDC.get(REQUEST_ID_MDC_KEY);
		if (requestId != null) {
			body.put("requestId", requestId);
		}
		return body;
	}

	/** Writes a problem+json response from a filter or entry point. */
	public static void write(HttpServletRequest request, HttpServletResponse response, int status, String code,
			String detail, Long retryAfterSeconds) throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		if (retryAfterSeconds != null) {
			response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
		}
		try {
			response.getWriter().write(MAPPER.writeValueAsString(
					body(status, code, detail, request.getRequestURI(), null)));
		} catch (JsonProcessingException ex) {
			response.getWriter().write("{\"status\":" + status + ",\"code\":\"" + code + "\"}");
		}
	}
}
