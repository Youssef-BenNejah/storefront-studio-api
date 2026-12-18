package com.attia.advanced_auth_api.exception;

/** Stable machine-readable error codes (BACKEND-API.md §12.4). Clients switch on these, never on {@code detail}. */
public final class ErrorCode {
	public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
	public static final String BAD_REQUEST = "BAD_REQUEST";
	public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
	public static final String TOKEN_EXPIRED = "TOKEN_EXPIRED";
	public static final String TOKEN_INVALID = "TOKEN_INVALID";
	public static final String BAD_CREDENTIALS = "BAD_CREDENTIALS";
	public static final String FORBIDDEN = "FORBIDDEN";
	public static final String NOT_FOUND = "NOT_FOUND";
	public static final String EMAIL_TAKEN = "EMAIL_TAKEN";
	public static final String CONFLICT = "CONFLICT";
	public static final String GONE = "GONE";
	public static final String UNPROCESSABLE = "UNPROCESSABLE";
	public static final String ACCOUNT_LOCKED = "ACCOUNT_LOCKED";
	public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";
	public static final String RATE_LIMITED = "RATE_LIMITED";
	public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
	public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
	public static final String STORE_SUSPENDED = "STORE_SUSPENDED";
	public static final String SLUG_TAKEN = "SLUG_TAKEN";
	public static final String DOMAIN_TAKEN = "DOMAIN_TAKEN";
	public static final String DOMAIN_INVALID = "DOMAIN_INVALID";
	public static final String DOMAIN_BLOCKED = "DOMAIN_BLOCKED";
	public static final String CURRENCY_LOCKED = "CURRENCY_LOCKED";
	public static final String CONTRAST_FAILED = "CONTRAST_FAILED";
	public static final String STALE_VERSION = "STALE_VERSION";
	public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";

	private ErrorCode() {
	}

	/** Fallback code for a bare HTTP status when no explicit code was given. */
	public static String forStatus(int status) {
		return switch (status) {
			case 400 -> BAD_REQUEST;
			case 401 -> UNAUTHENTICATED;
			case 403 -> FORBIDDEN;
			case 404 -> NOT_FOUND;
			case 405 -> METHOD_NOT_ALLOWED;
			case 409 -> CONFLICT;
			case 410 -> GONE;
			case 422 -> UNPROCESSABLE;
			case 423 -> ACCOUNT_LOCKED;
			case 429 -> RATE_LIMITED;
			default -> status >= 500 ? INTERNAL_ERROR : BAD_REQUEST;
		};
	}
}
