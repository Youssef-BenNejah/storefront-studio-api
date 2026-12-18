package com.attia.advanced_auth_api.dto;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

/**
 * Binds {@code ?page=&pageSize=&sort=} (BACKEND-API.md §3.4) as a controller argument and turns it into a
 * {@link Pageable}. {@code page} is 1-based, {@code pageSize} defaults to 20 and is capped at 100, {@code sort}
 * is a comma-separated list of {@code field} or {@code -field}.
 */
@Getter
@Setter
public class PageRequestParams {
	public static final int DEFAULT_PAGE_SIZE = 20;
	public static final int MAX_PAGE_SIZE = 100;

	private int page = 1;
	private int pageSize = DEFAULT_PAGE_SIZE;
	private String sort;

	public Pageable toPageable() {
		return toPageable(null);
	}

	/** @param allowedSortFields whitelist; {@code null} accepts any field name */
	public Pageable toPageable(Set<String> allowedSortFields) {
		int safePage = Math.max(page, 1);
		int safeSize = pageSize < 1 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
		return PageRequest.of(safePage - 1, safeSize, parseSort(allowedSortFields));
	}

	private Sort parseSort(Set<String> allowed) {
		if (sort == null || sort.isBlank()) {
			return Sort.unsorted();
		}
		List<Sort.Order> orders = new ArrayList<>();
		for (String raw : sort.split(",")) {
			String token = raw.trim();
			if (token.isEmpty()) {
				continue;
			}
			boolean desc = token.startsWith("-");
			String field = desc ? token.substring(1) : token;
			if (!field.matches("[A-Za-z][A-Za-z0-9_.]*") || (allowed != null && !allowed.contains(field))) {
				throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Unknown sort field: " + field);
			}
			orders.add(desc ? Sort.Order.desc(field) : Sort.Order.asc(field));
		}
		return Sort.by(orders);
	}
}
