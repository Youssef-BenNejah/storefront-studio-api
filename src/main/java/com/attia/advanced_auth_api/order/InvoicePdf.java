package com.attia.advanced_auth_api.order;

import com.attia.advanced_auth_api.store.StoreDocument;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A one-page A4 invoice / packing slip written straight as PDF 1.4 text (Helvetica, WinAnsi). No library: the page
 * only needs lines of text, and keeping it dependency-free means nothing to patch. Characters outside Latin-1 are
 * replaced by {@code ?} (the standard font cannot draw them).
 */
final class InvoicePdf {
	private static final int MARGIN = 56;
	private static final int TOP = 790;
	private static final int MAX_LINES = 52;

	private InvoicePdf() {
	}

	static byte[] render(StoreDocument store, OrderDocument order) {
		List<String[]> rows = new ArrayList<>();
		String storeName = store.getIdentity() == null ? "Store" : store.getIdentity().getName();
		rows.add(new String[] {"B", "18", storeName});
		rows.add(new String[] {"R", "10", "Invoice / packing slip " + order.getNumber()});
		rows.add(new String[] {"R", "10", "Date: " + order.getPlacedAt()});
		rows.add(new String[] {"R", "10", " "});
		rows.add(new String[] {"B", "11", "Bill to"});
		rows.add(new String[] {"R", "10", order.getCustomerName() + " <" + order.getEmail() + ">"});
		OrderDocument.ShippingAddress a = order.getShippingAddress();
		if (a != null && a.getAddress() != null && !a.getAddress().isBlank()) {
			rows.add(new String[] {"R", "10", a.getAddress() + ", " + a.getPostalCode() + " " + a.getCity()
					+ ", " + a.getCountry()});
		}
		rows.add(new String[] {"R", "10", "Delivery: " + order.getDelivery() + "   Payment: "
				+ order.getPaymentMethod() + " (" + order.getPaymentStatus() + ")"});
		rows.add(new String[] {"R", "10", " "});
		rows.add(new String[] {"B", "11", "Qty   Item                                             Unit        Line"});
		for (OrderDocument.Line l : order.getLines()) {
			String title = l.getTitle().length() > 44 ? l.getTitle().substring(0, 44) : l.getTitle();
			String options = l.getSelections() == null || l.getSelections().isEmpty() ? ""
					: " (" + String.join(", ", l.getSelections().values()) + ")";
			rows.add(new String[] {"R", "10", String.format("%-5d %-48s %10s %10s", l.getQuantity(),
					title + options, l.getPrice().toPlainString(),
					l.getPrice().multiply(java.math.BigDecimal.valueOf(l.getQuantity())).toPlainString())});
		}
		rows.add(new String[] {"R", "10", " "});
		String cur = order.getCurrency() == null ? "" : " " + order.getCurrency();
		rows.add(new String[] {"R", "10", "Subtotal: " + order.getSubtotal().toPlainString() + cur});
		rows.add(new String[] {"R", "10", "Discount: -" + order.getDiscount().toPlainString() + cur
				+ (order.getCoupon() == null ? "" : "  (" + order.getCoupon() + ")")});
		rows.add(new String[] {"R", "10", "Shipping: " + order.getShipping().toPlainString() + cur});
		rows.add(new String[] {"R", "10", "Tax: " + order.getTax().toPlainString() + cur});
		rows.add(new String[] {"B", "12", "Total: " + order.getTotal().toPlainString() + cur});
		if (rows.size() > MAX_LINES) {
			rows = new ArrayList<>(rows.subList(0, MAX_LINES));
		}
		StringBuilder content = new StringBuilder();
		int y = TOP;
		for (String[] row : rows) {
			int size = Integer.parseInt(row[1]);
			content.append("BT /").append("B".equals(row[0]) ? "F2" : "F1").append(' ').append(size).append(" Tf ")
					.append(MARGIN).append(' ').append(y).append(" Td (").append(escape(row[2])).append(") Tj ET\n");
			y -= size + 6;
		}
		byte[] stream = content.toString().getBytes(StandardCharsets.ISO_8859_1);
		return assemble(stream);
	}

	private static byte[] assemble(byte[] stream) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		List<Integer> offsets = new ArrayList<>();
		write(out, "%PDF-1.4\n");
		String[] objects = {
				"<< /Type /Catalog /Pages 2 0 R >>",
				"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
				"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R "
						+ "/F2 6 0 R >> >> >>",
				null,
				"<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>",
				"<< /Type /Font /Subtype /Type1 /BaseFont /Courier-Bold /Encoding /WinAnsiEncoding >>"};
		for (int i = 0; i < objects.length; i++) {
			offsets.add(out.size());
			write(out, (i + 1) + " 0 obj\n");
			if (objects[i] == null) {
				write(out, "<< /Length " + stream.length + " >>\nstream\n");
				out.writeBytes(stream);
				write(out, "\nendstream");
			} else {
				write(out, objects[i]);
			}
			write(out, "\nendobj\n");
		}
		int xref = out.size();
		write(out, "xref\n0 " + (objects.length + 1) + "\n0000000000 65535 f \n");
		for (int offset : offsets) {
			write(out, String.format("%010d 00000 n \n", offset));
		}
		write(out, "trailer\n<< /Size " + (objects.length + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
		return out.toByteArray();
	}

	private static void write(ByteArrayOutputStream out, String text) {
		out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
	}

	/** PDF string escaping plus a Latin-1 filter. */
	private static String escape(String text) {
		StringBuilder sb = new StringBuilder();
		for (char c : text.toCharArray()) {
			if (c == '(' || c == ')' || c == '\\') {
				sb.append('\\').append(c);
			} else if (c < 32 || c > 255) {
				sb.append('?');
			} else {
				sb.append(c);
			}
		}
		return sb.toString();
	}
}
