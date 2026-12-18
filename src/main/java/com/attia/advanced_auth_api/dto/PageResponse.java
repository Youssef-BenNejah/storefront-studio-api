package com.attia.advanced_auth_api.dto;

import java.util.List;
import java.util.function.Function;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Page;

/** The {@code data} payload of every list endpoint (BACKEND-API.md §3.2). {@code page} is 1-based. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PageResponse<T> {
	private List<T> items;
	private int page;
	private int pageSize;
	private long total;
	private int totalPages;

	public static <S, T> PageResponse<T> of(Page<S> page, Function<S, T> mapper) {
		return PageResponse.<T>builder()
				.items(page.getContent().stream().map(mapper).toList())
				.page(page.getNumber() + 1)
				.pageSize(page.getSize())
				.total(page.getTotalElements())
				.totalPages(page.getTotalPages())
				.build();
	}

	public static <T> PageResponse<T> of(Page<T> page) {
		return of(page, Function.identity());
	}
}
