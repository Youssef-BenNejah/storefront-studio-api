package com.attia.advanced_auth_api.exception;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A {@link ResponseStatusException} that also carries a stable {@code code}, optional {@code errors[]} and an
 * optional {@code Retry-After}.
 */
public class ApiException extends ResponseStatusException {
	private final String code;
	private final Long retryAfterSeconds;
	private final List<FieldIssue> errors;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, null, null);
	}

	public ApiException(HttpStatus status, String code, String message, Long retryAfterSeconds) {
		this(status, code, message, retryAfterSeconds, null);
	}

	public ApiException(HttpStatus status, String code, String message, List<FieldIssue> errors) {
		this(status, code, message, null, errors);
	}

	private ApiException(HttpStatus status, String code, String message, Long retryAfterSeconds,
			List<FieldIssue> errors) {
		super(status, message);
		this.code = code;
		this.retryAfterSeconds = retryAfterSeconds;
		this.errors = errors;
	}

	public String getCode() {
		return code;
	}

	public Long getRetryAfterSeconds() {
		return retryAfterSeconds;
	}

	public List<FieldIssue> getErrors() {
		return errors;
	}
}
