package com.attia.advanced_auth_api.catalog;

import com.attia.advanced_auth_api.design.Mulberry32;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.reference.ReferenceModels.CatalogSeed;
import com.attia.advanced_auth_api.reference.ReferenceModels.RealGroup;
import com.attia.advanced_auth_api.reference.ReferenceModels.RealItem;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Port of {@code generateCatalog} / {@code generateRealCatalog} ({@code lib/data/catalogs.ts}): real products
 * with real photos, deterministic for a given seed. Ids are assigned by Mongo when the documents are saved.
 */
@Component
public class CatalogSeeder {
	public static final List<String> DEFAULT_COLORS = List.of("#222222", "#cccccc", "#eeeeee");
	private static final List<Map<String, String>> EDITIONS = List.of(
			Map.of("en", "Signature", "fr", "Signature", "ar", "سيغنتشر"),
			Map.of("en", "Essential", "fr", "Essentiel", "ar", "أساسي"),
			Map.of("en", "Limited", "fr", "Édition limitée", "ar", "إصدار محدود"));

	/** A generated catalog before persistence; products point at categories by index. */
	public record Generated(List<CategoryDocument> categories, List<ProductDocument> products,
			List<Integer> productCategoryIndex) {
	}

	private final ReferenceData reference;

	public CatalogSeeder(ReferenceData reference) {
		this.reference = reference;
	}

	public static String slugify(String value) {
		String normalized = Normalizer.normalize(value.toLowerCase(), Normalizer.Form.NFD)
				.replaceAll("[\\u0300-\\u036f]", "")
				.replaceAll("[^a-z0-9\\u0600-\\u06ff]+", "-");
		return normalized.replaceAll("^-|-$", "");
	}

	public Generated generate(String type, String language, long seed, int count, List<String> colors) {
		List<RealGroup> groups = reference.realCatalog().getOrDefault(type, List.of());
		CatalogSeed data = reference.catalogSeeds().getOrDefault(type, reference.catalogSeeds().get("general"));
		Mulberry32 random = new Mulberry32(seed);
		List<CategoryDocument> categories = new ArrayList<>();
		for (int index = 0; index < groups.size(); index++) {
			RealGroup g = groups.get(index);
			String src = g.items().isEmpty() || g.items().get(0).images().isEmpty() ? null
					: g.items().get(0).images().get(0);
			categories.add(CategoryDocument.builder()
					.name(g.name().get(language))
					.slug(slugify(g.name().get("en")))
					.description(data.detail().get(language))
					.art(new ArtDescriptor(type, index, 0, colors, src))
					.position(index)
					.build());
		}
		record Picked(RealItem item, int groupIndex, int lap) {
		}
		List<Picked> picked = new ArrayList<>();
		int longest = groups.stream().mapToInt(g -> g.items().size()).max().orElse(0);
		for (int lap = 0; picked.size() < count && lap < 4; lap++) {
			for (int r = 0; r < longest && picked.size() < count; r++) {
				for (int gi = 0; gi < groups.size() && picked.size() < count; gi++) {
					if (r < groups.get(gi).items().size()) {
						picked.add(new Picked(groups.get(gi).items().get(r), gi, lap));
					}
				}
			}
		}
		List<ProductDocument> products = new ArrayList<>();
		List<Integer> categoryIndex = new ArrayList<>();
		for (int index = 0; index < picked.size(); index++) {
			Picked p = picked.get(index);
			RealItem item = p.item();
			String title = p.lap() == 0 ? item.title()
					: item.title() + " · " + EDITIONS.get(p.lap() % EDITIONS.size()).get(language);
			double price = Math.round(item.price() * (1 + p.lap() * 0.08) * 100) / 100.0;
			List<ProductDocument.Image> images = new ArrayList<>();
			for (int view = 0; view < item.images().size(); view++) {
				String src = item.images().get(view);
				images.add(new ProductDocument.Image(null, src,
						new ArtDescriptor(type, index % 6, view, colors, src), title, view));
			}
			while (images.size() < 3 && !images.isEmpty()) {
				ProductDocument.Image first = images.get(0);
				int view = images.size();
				images.add(new ProductDocument.Image(null, first.getUrl(),
						new ArtDescriptor(type, index % 6, view, colors, first.getArt().getSrc()), title, view));
			}
			String description = "en".equals(language) ? item.description()
					: title + ". " + data.detail().get(language);
			int stock = 4 + (int) Math.floor(random.next() * 32);
			int reviewCount = 8 + (int) Math.floor(random.next() * 180);
			products.add(ProductDocument.builder()
					.title(title)
					.slug(slugify(item.title()) + "-" + (index + 1))
					.description(description)
					.price(BigDecimal.valueOf(price))
					.compareAtPrice(index % 5 == 0 ? BigDecimal.valueOf(Math.round(price * 1.2)) : null)
					.stock(stock)
					.sku(type.substring(0, 3).toUpperCase() + "-" + String.format("%03d", index + 1))
					.images(images)
					.tags(index % 3 == 0 ? new ArrayList<>(List.of("new", "bestseller"))
							: new ArrayList<>(List.of("bestseller")))
					.rating(Math.min(5, Math.max(4, Math.round(item.rating() * 10) / 10.0)))
					.reviewCount(reviewCount)
					.variants(variantsFor(type, language))
					.status("active")
					.seoTitle(title)
					.seoDescription(item.description().substring(0, Math.min(150, item.description().length())))
					.build());
			categoryIndex.add(p.groupIndex());
		}
		return new Generated(categories, products, categoryIndex);
	}

	private static List<ProductDocument.Variant> variantsFor(String type, String language) {
		if ("fashion".equals(type)) {
			return List.of(
					new ProductDocument.Variant("size", "fr".equals(language) ? "Taille"
							: "ar".equals(language) ? "المقاس" : "Size", List.of("XS", "S", "M", "L", "XL")),
					new ProductDocument.Variant("color", "fr".equals(language) ? "Couleur"
							: "ar".equals(language) ? "اللون" : "Color", List.of("Natural", "Ink", "Clay")));
		}
		return List.of(new ProductDocument.Variant("option", "fr".equals(language) ? "Option"
				: "ar".equals(language) ? "الخيار" : "Option", List.of("Classic", "Gift wrapped")));
	}
}
