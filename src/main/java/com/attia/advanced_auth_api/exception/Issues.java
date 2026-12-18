package com.attia.advanced_auth_api.exception;

import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;

/** Collects field problems while a request is validated by hand; {@link #throwIfAny()} raises one 400 with all of them. */
public final class Issues {
	private final List<FieldIssue> items = new ArrayList<>();

	public Issues add(String field, String message) {
		items.add(new FieldIssue(field, message));
		return this;
	}

	public boolean isEmpty() {
		return items.isEmpty();
	}

	public List<FieldIssue> items() {
		return List.copyOf(items);
	}

	public void throwIfAny() {
		if (!items.isEmpty()) {
			throw asException();
		}
	}

	public ApiException asException() {
		String detail = items.stream().map(i -> i.field() + ": " + i.message()).reduce((a, b) -> a + ", " + b)
				.orElse("Validation failed");
		return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, detail, items());
	}

	/** A 409 that also names the offending field so a form can show it under the input. */
	public static ApiException conflict(String code, String field, String message) {
		return new ApiException(HttpStatus.CONFLICT, code, message, List.of(new FieldIssue(field, message)));
	}
}
