package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.domain.DomainRecords;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.util.List;
import java.util.stream.Collectors;

/** The text files of the ZIP; the wording mirrors the frontend's {@code lib/export/zip.ts}. */
public final class ExportTexts {
	private ExportTexts() {
	}

	public static String dnsSetup(StoreDocument store) {
		String domain = store.getDomain().getName();
		String registrar = store.getDomain().getRegistrar() == null ? "your DNS provider"
				: store.getDomain().getRegistrar();
		String table = DomainRecords.forDomain(store.getDomain(), "IP address of your host").stream()
				.map(r -> "| " + r.type() + " | " + r.host() + " | " + r.value() + " |")
				.collect(Collectors.joining("\n"));
		return "# DNS setup for " + domain + "\n\nAdd these records at your registrar (" + registrar + "):\n\n"
				+ "| Type | Host | Value |\n| ---- | ---- | ----- |\n" + table + "\n\n"
				+ "DNS changes can take a few minutes up to 48 hours to propagate. Once the records resolve, your "
				+ "host issues an HTTPS certificate automatically.\n\n"
				+ "Recommended redirects: www \u2192 " + domain + " (301) and http \u2192 https.\n";
	}

	public static String readme(StoreDocument store, boolean standalone) {
		String domain = store.getDomain().getName();
		return "# " + store.getIdentity().getName() + "\n\n"
				+ "This folder is a complete static copy of your Storefront Studio website.\n\n"
				+ "## Run it locally\n```\nnpx serve .\n```\n"
				+ "Do not open index.html straight from the file system: the site loads `store.config.json` over "
				+ "HTTP.\n\n"
				+ "## Deploy\nUpload this folder to any static host.\n"
				+ "- **Netlify**: drag the folder onto app.netlify.com/drop. `_redirects` is included.\n"
				+ "- **Vercel**: `vercel --prod` inside this folder. `vercel.json` is included.\n"
				+ "- **GitHub Pages / Cloudflare Pages**: publish the folder. `CNAME` is included for " + domain
				+ ".\n\nThen follow DNS-SETUP.md to point " + domain + " at your host.\n\n"
				+ "## What is inside\n- `index.html` and `assets/`: the storefront"
				+ (standalone ? " and admin dashboard" : "") + ".\n"
				+ "- `store.config.json`: your whole store (design, catalog, orders). Edit it to change content.\n"
				+ "- The admin dashboard is at `/#/admin`. Orders and edits are stored in the visitor's browser "
				+ "(this export has no server).\n"
				+ (standalone ? "" : "\n> The standalone build was not available when exporting, so this archive "
						+ "holds the config and docs only.\n")
				+ "\n## Notes\nEverything is simulated: payments, emails and DNS. Add a backend before taking real "
				+ "orders. Product photos you uploaded are linked from the platform and need internet access.\n";
	}

	public static String redirects(String domain) {
		return "/* /index.html 200\nhttp://www." + domain + "/* https://" + domain + "/:splat 301!\nhttps://www."
				+ domain + "/* https://" + domain + "/:splat 301!\n";
	}

	public static String vercel(String domain) {
		return "{\n  \"cleanUrls\": true,\n  \"trailingSlash\": false,\n  \"redirects\": [\n    {\n"
				+ "      \"source\": \"/:path*\",\n      \"has\": [{ \"type\": \"host\", \"value\": \"www." + domain
				+ "\" }],\n      \"destination\": \"https://" + domain
				+ "/:path*\",\n      \"permanent\": true\n    }\n  ]\n}\n";
	}

	public static String robots(String domain) {
		return "User-agent: *\nAllow: /\nSitemap: https://" + domain + "/sitemap.xml\n";
	}

	public static String sitemap(String domain, List<ProductDocument> products) {
		StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
		out.append("  <url><loc>https://").append(domain).append("/</loc></url>\n");
		for (ProductDocument p : products) {
			if ("active".equals(p.getStatus())) {
				out.append("  <url><loc>https://").append(domain).append("/#/products/").append(xml(p.getSlug()))
						.append("</loc></url>\n");
			}
		}
		return out.append("</urlset>\n").toString();
	}

	/** Never holds a password: provisioning only ever shows a temporary one once, through I-02. */
	public static String credentials(StoreDocument store, String email) {
		String domain = store.getDomain().getName();
		return "Store: " + store.getIdentity().getName() + "\nAdmin: https://" + domain + "/#/admin\nEmail: "
				+ email + "\nPassword: (not stored. Use the password you chose, or the temporary one shown once on "
				+ "the success screen.)\n\nKeep this file private and change the password after first login.\n";
	}

	private static String xml(String value) {
		return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
