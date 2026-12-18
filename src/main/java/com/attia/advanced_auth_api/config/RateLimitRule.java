package com.attia.advanced_auth_api.config;

import java.time.Duration;

/**
 * One rate-limit rule of BACKEND-API.md §9.1.
 *
 * @param name     bucket key prefix, unique per rule
 * @param path     exact request path the rule applies to (POST only)
 * @param capacity requests allowed per {@code window}
 * @param window   refill window
 * @param byEmail  when true the bucket key is IP + the {@code email} field of the JSON body
 */
public record RateLimitRule(String name, String path, int capacity, Duration window, boolean byEmail) {
}
