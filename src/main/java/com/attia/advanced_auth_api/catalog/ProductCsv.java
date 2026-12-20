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

	/** Minimal RFC 4180 reader: quoted cells, doubled quotes, CRLF or LF, optional BOM. Returns the data rows keyed by header. */
	public static List<Map<String, String>> parse(String text) {
		String src = text.startsWith("\ufeff") ? text.substring(1) : text;
		List<List<String>> rows = new java.util.ArrayList<>();
		List<String> row = new java.util.ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < src.length(); i++) {
			char c = src.charAt(i);
			if (quoted) {
				if (c == '"' && i + 1 < src.length() && src.charAt(i + 1) == '"') {
					cell.append('"');
					i++;
				} else if (c == '"') {
					quoted = false;
				} else {
					cell.append(c);
				}
			} else if (c == '"') {
				quoted = true;
			} else if (c == ',') {
				row.add(cell.toString());
				cell.setLength(0);
			} else if (c == '\n' || c == '\r') {
				if (c == '\r' && i + 1 < src.length() && src.charAt(i + 1) == '\n') {
					i++;
				}
				row.add(cell.toString());
				cell.setLength(0);
				rows.add(row);
				row = new java.util.ArrayList<>();
			} else {
				cell.append(c);
			}
		}
		if (cell.length() > 0 || !row.isEmpty()) {
			row.add(cell.toString());
			rows.add(row);
		}
		List<Map<String, String>> out = new java.util.ArrayList<>();
		if (rows.isEmpty()) {
			return out;
		}
		List<String> head = rows.get(0).stream().map(h -> h.trim().toLowerCase(java.util.Locale.ROOT)).toList();
		for (int r = 1; r < rows.size(); r++) {
			List<String> cells = rows.get(r);
			if (cells.stream().allMatch(String::isBlank)) {
				continue;
			}
			Map<String, String> m = new java.util.LinkedHashMap<>();
			for (int c = 0; c < head.size(); c++) {
				m.put(head.get(c), c < cells.size() ? cells.get(c).trim() : "");
			}
			out.add(m);
		}
		return out;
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
