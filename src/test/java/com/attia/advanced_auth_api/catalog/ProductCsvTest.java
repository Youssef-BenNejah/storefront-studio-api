package com.attia.advanced_auth_api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProductCsvTest {
	@Test
	void escapesQuotesCommasAndNewlines() {
		assertThat(ProductCsv.cell("plain")).isEqualTo("plain");
		assertThat(ProductCsv.cell("a,b")).isEqualTo("\"a,b\"");
		assertThat(ProductCsv.cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
		assertThat(ProductCsv.cell("two\nlines")).isEqualTo("\"two\nlines\"");
		assertThat(ProductCsv.cell(null)).isEmpty();
	}

	@Test
	void neutralisesSpreadsheetFormulas() {
		assertThat(ProductCsv.cell("=HYPERLINK(\"http://x\")")).startsWith("\"'=");
		assertThat(ProductCsv.cell("+1")).isEqualTo("'+1");
		assertThat(ProductCsv.cell("@cmd")).isEqualTo("'@cmd");
		assertThat(ProductCsv.cell("-5")).isEqualTo("'-5");
	}

	@Test
	void writesAHeaderAndOneRowPerProduct() {
		ProductDocument p = ProductDocument.builder().id("1").title("Lamp, big").slug("lamp").sku("L-1")
				.status("active").price(new BigDecimal("12.50")).stock(3).categoryId("c1").description("=x")
				.tags(List.of("a", "b")).build();
		String csv = new String(ProductCsv.write(List.of(p), Map.of("c1", "Home")), StandardCharsets.UTF_8);
		String[] lines = csv.substring(1).split("\r\n");
		assertThat(lines[0]).startsWith("id,title,slug,sku,status,price");
		assertThat(lines[1]).contains("\"Lamp, big\"").contains("12.50").contains("Home").contains("a;b")
				.endsWith("'=x");
	}
}
