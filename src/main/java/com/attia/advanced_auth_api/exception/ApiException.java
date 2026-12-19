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
	private final java.util.Map<String, Object> extra;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, null, null);
	}

	public ApiException(HttpStatus status, String code, String message, Long retryAfterSeconds) {
		this(status, code, message, retryAfterSeconds, null);
	}

	public ApiException(HttpStatus status, String code, String message, List<FieldIssue> errors) {
		this(status, code, message, null, errors);
	}

	/** A problem that also carries extra top-level members, e.g. {@code { productId, available }}. */
	public ApiException(HttpStatus status, String code, String message, java.util.Map<String, Object> extra) {
		super(status, message);
		this.code = code;
		this.retryAfterSeconds = null;
		this.errors = null;
		this.extra = extra == null ? java.util.Map.of() : java.util.Map.copyOf(extra);
	}

	private ApiException(HttpStatus status, String code, String message, Long retryAfterSeconds,
			List<FieldIssue> errors) {
		super(status, message);
		this.code = code;
		this.retryAfterSeconds = retryAfterSeconds;
		this.errors = errors;
		this.extra = java.util.Map.of();
	}

	public java.util.Map<String, Object> getExtra() {
		return extra;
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
