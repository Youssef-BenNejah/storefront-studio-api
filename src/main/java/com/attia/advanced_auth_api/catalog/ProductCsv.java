package com.attia.advanced_auth_api.catalog;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** CSV export of products (M-10). Cells that start with a formula character are neutralised for spreadsheets. */
public final class ProductCsv {
	private static final List<String> HEADER = List.of("id", "title", "slug", "sku", "status", "price",
			"compareAtPrice", "stock", "category", "tags", "description");

	private ProductCsv() {
	}

	public static byte[] write(List<ProductDocument> products, Map<String, String> categoryNames) {
		StringBuilder out = new StringBuilder("\ufeff");
		out.append(String.join(",", HEADER)).append("\r\n");
		for (ProductDocument p : products) {
			out.append(String.join(",",
					cell(p.getId()), cell(p.getTitle()), cell(p.getSlug()), cell(p.getSku()), cell(p.getStatus()),
					cell(p.getPrice().toPlainString()),
					cell(p.getCompareAtPrice() == null ? "" : p.getCompareAtPrice().toPlainString()),
					cell(String.valueOf(p.getStock())), cell(categoryNames.getOrDefault(p.getCategoryId(), "")),
					cell(String.join(";", p.getTags())), cell(p.getDescription()))).append("\r\n");
		}
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	public static String cell(String value) {
		String v = value == null ? "" : value;
		if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
			v = "'" + v;
		}
		if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
			v = "\"" + v.replace("\"", "\"\"") + "\"";
		}
		return v;
	}
}
