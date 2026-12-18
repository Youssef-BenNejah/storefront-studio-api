package com.attia.advanced_auth_api.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.exception.ApiException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class PageParamsTest {
	@Test
	void defaults_areFirstPage_of20_unsorted() {
		Pageable pageable = new PageRequestParams().toPageable();

		assertThat(pageable.getPageNumber()).isZero();
		assertThat(pageable.getPageSize()).isEqualTo(20);
		assertThat(pageable.getSort().isUnsorted()).isTrue();
	}

	@Test
	void pageIsOneBased() {
		PageRequestParams params = new PageRequestParams();
		params.setPage(3);

		assertThat(params.toPageable().getPageNumber()).isEqualTo(2);
	}

	@Test
	void pageSizeIsCappedAt100_andNonsenseFallsBackToDefaults() {
		PageRequestParams params = new PageRequestParams();
		params.setPageSize(5000);
		params.setPage(-4);
		assertThat(params.toPageable().getPageSize()).isEqualTo(100);
		assertThat(params.toPageable().getPageNumber()).isZero();

		params.setPageSize(0);
		assertThat(params.toPageable().getPageSize()).isEqualTo(20);
	}

	@Test
	void sortParsesCommaSeparatedFieldsWithMinusForDescending() {
		PageRequestParams params = new PageRequestParams();
		params.setSort("-createdAt, name");

		Sort sort = params.toPageable().getSort();

		assertThat(sort.getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
		assertThat(sort.getOrderFor("name").getDirection()).isEqualTo(Sort.Direction.ASC);
	}

	@Test
	void sortRejectsFieldsOutsideTheWhitelist_andOperatorInjection() {
		PageRequestParams params = new PageRequestParams();
		params.setSort("passwordHash");
		assertThatThrownBy(() -> params.toPageable(Set.of("createdAt")))
				.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(400));

		params.setSort("$where");
		assertThatThrownBy(params::toPageable).isInstanceOf(ApiException.class);
	}

	@Test
	void pageResponse_mapsSpringPageToTheEnvelopeShape() {
		Page<Integer> page = new PageImpl<>(List.of(1, 2, 3), PageRequest.of(1, 3), 8);

		PageResponse<String> response = PageResponse.of(page, n -> "n" + n);

		assertThat(response.getItems()).containsExactly("n1", "n2", "n3");
		assertThat(response.getPage()).isEqualTo(2);
		assertThat(response.getPageSize()).isEqualTo(3);
		assertThat(response.getTotal()).isEqualTo(8);
		assertThat(response.getTotalPages()).isEqualTo(3);
	}
}
