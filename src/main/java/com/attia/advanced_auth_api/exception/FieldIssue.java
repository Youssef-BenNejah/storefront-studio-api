package com.attia.advanced_auth_api.exception;

/** One entry of the {@code errors[]} array of a problem body. */
public record FieldIssue(String field, String message) {
}
