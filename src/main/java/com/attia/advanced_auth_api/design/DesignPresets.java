package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.reference.ReferenceModels.CatalogSeed;
import com.attia.advanced_auth_api.reference.ReferenceModels.FontPair;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Port of {@code applyStylePreset}, {@code createDefaultDesign} and friends from {@code lib/data/defaults.ts}. */
@Component
public class DesignPresets {
	public static final List<String> PRESETS = List.of("minimal", "luxury", "streetwear", "organic", "playful",
			"brutalist", "futuristic", "vintage");
	public static final List<String> SECTION_IDS = List.of("announcement", "header", "hero", "categories", "products",
			"promo", "story", "testimonials", "features", "instagram", "newsletter", "faq", "footer");

	private static final Map<String, String> STYLE_MAP = Map.of(
			"fashion", "luxury",
			"perfume-beauty", "luxury",
			"electronics", "futuristic",
			"food-grocery", "organic",
			"home-decor", "organic",
			"jewelry", "luxury",
			"sports", "streetwear",
			"books-stationery", "vintage",
			"kids-toys", "playful",
			"general", "minimal");
	private static final Map<String, String> PALETTE_FOR = Map.of(
			"fashion", "mono-luxe",
			"perfume-beauty", "noir-gold",
			"electronics", "midnight-ink",
			"food-grocery", "olive-grove",
			"home-decor", "terracotta",
			"jewelry", "desert-rose",
			"sports", "neon-acid",
			"books-stationery", "citrus-paper",
			"kids-toys", "sunset-pop",
			"general", "arctic-mint");

	private final ReferenceData reference;

	public DesignPresets(ReferenceData reference) {
		this.reference = reference;
	}

	public static List<DesignConfig.Section> defaultSections() {
		List<DesignConfig.Section> sections = new ArrayList<>();
		for (String id : SECTION_IDS) {
			sections.add(new DesignConfig.Section(id, true, 1));
		}
		return sections;
	}

	public DesignConfig applyStylePreset(DesignConfig design, String preset) {
		DesignConfig next = design.copy();
		next.setStylePreset(preset);
		DesignConfig.Layout layout = next.getLayout();
		DesignConfig.Surface surface = next.getSurface();
		DesignConfig.Button button = next.getComponents().getButton();
		DesignConfig.Typography type = next.getTypography();
		switch (preset) {
			case "minimal" -> {
				next.setShape(new DesignConfig.Shape(8, "hairline", "none"));
				next.setMotion("subtle");
				layout.setDensity("comfortable");
				layout.setDividers("line");
				layout.setGrid("uniform");
				surface.setTexture("flat");
				surface.setImageShape("4:5");
				surface.setImageHover("zoom");
			}
			case "luxury" -> {
				next.setShape(new DesignConfig.Shape(2, "hairline", "soft"));
				layout.setDensity("spacious");
				layout.setDividers("line");
				layout.setGrid("featured");
				surface.setTexture("grain");
				surface.setImageShape("3:4");
				surface.setImageHover("swap");
				button.setShape("rect");
				button.setFill("solid");
				button.setCaseStyle("upper");
				type.setHeadingFont("DM Serif Display");
				type.setBodyFont("DM Sans");
				type.setHeadingTracking(0.01);
				type.setHeadingWeight(400);
				next.getComponents().getProductCard().setVariant(4);
			}
			case "streetwear" -> {
				next.setShape(new DesignConfig.Shape(0, "thick", "offset"));
				layout.setDensity("compact");
				layout.setDividers("slant");
				layout.setGrid("carousel");
				surface.setTexture("dots");
				surface.setImageShape("square");
				surface.setImageHover("swap");
				button.setShape("rect");
				button.setFill("offset3d");
				button.setCaseStyle("upper");
				type.setHeadingFont("Bebas Neue");
				type.setBodyFont("Roboto");
				type.setHeadingCase("uppercase");
				type.setHeadingWeight(400);
				next.getComponents().getProductCard().setVariant(3);
			}
			case "organic" -> {
				next.setShape(new DesignConfig.Shape(24, "none", "soft"));
				layout.setDensity("spacious");
				layout.setDividers("curve");
				layout.setGrid("masonry");
				surface.setTexture("paper");
				surface.setImageShape("arch");
				surface.setImageHover("zoom");
				button.setShape("pill");
				button.setFill("solid");
				type.setHeadingFont("Fraunces");
				type.setBodyFont("Manrope");
				next.getComponents().getProductCard().setVariant(7);
			}
			case "playful" -> {
				next.setShape(new DesignConfig.Shape(24, "regular", "offset"));
				layout.setDensity("comfortable");
				layout.setDividers("wave");
				layout.setGrid("featured");
				surface.setTexture("mesh");
				surface.setImageShape("blob");
				surface.setImageHover("tilt");
				button.setShape("pill");
				button.setFill("gradient");
				button.setHover("lift");
				next.setMotion("expressive");
				type.setHeadingFont("Syne");
				type.setBodyFont("Inter");
				type.setHeadingWeight(700);
				next.getComponents().getProductCard().setVariant(8);
			}
			case "brutalist" -> {
				next.setShape(new DesignConfig.Shape(0, "double", "offset"));
				layout.setDensity("compact");
				layout.setDividers("zigzag");
				layout.setGrid("uniform");
				surface.setTexture("flat");
				surface.setImageShape("square");
				surface.setImageHover("border");
				button.setShape("cut");
				button.setFill("outline");
				button.setCaseStyle("upper");
				type.setHeadingFont("Archivo");
				type.setBodyFont("Archivo");
				type.setHeadingCase("uppercase");
				type.setHeadingWeight(900);
			}
			case "futuristic" -> {
				next.setShape(new DesignConfig.Shape(16, "hairline", "glow"));
				layout.setDensity("comfortable");
				layout.setDividers("slant");
				layout.setGrid("uniform");
				surface.setTexture("dots");
				surface.setImageShape("16:9");
				surface.setImageHover("zoom");
				button.setShape("cut");
				button.setFill("gradient");
				type.setHeadingFont("Space Grotesk");
				type.setBodyFont("Work Sans");
				type.setHeadingWeight(600);
				next.getComponents().getProductCard().setVariant(6);
			}
			case "vintage" -> {
				next.setShape(new DesignConfig.Shape(4, "regular", "long"));
				layout.setDensity("spacious");
				layout.setDividers("line");
				layout.setGrid("masonry");
				surface.setTexture("paper");
				surface.setImageShape("4:5");
				surface.setImageHover("none");
				button.setShape("rounded");
				button.setFill("outline");
				type.setHeadingFont("Cormorant Garamond");
				type.setBodyFont("Montserrat");
				type.setHeadingWeight(600);
				next.getComponents().getProductCard().setVariant(4);
			}
			default -> {
				// unknown preset: leave the design untouched except for the preset id (same as the frontend)
			}
		}
		return next;
	}

	public DesignConfig createDefaultDesign(String type, String language, long seed) {
		List<FontPair> fonts = reference.fontPairs();
		FontPair pair = switch (type) {
			case "fashion" -> fonts.get(4);
			case "sports" -> fonts.get(5);
			case "perfume-beauty", "jewelry" -> fonts.get(2);
			case "electronics" -> fonts.get(3);
			case "food-grocery", "home-decor" -> fonts.get(6);
			case "kids-toys" -> fonts.get(7);
			default -> fonts.get(0);
		};
		boolean arabic = "ar".equals(language);
		DesignConfig base = new DesignConfig();
		base.setSeed(seed);
		base.setStylePreset(STYLE_MAP.getOrDefault(type, "minimal"));
		base.setPalette(reference.palette(PALETTE_FOR.getOrDefault(type, "arctic-mint")).tokens().copy());
		base.setDarkMode("electronics".equals(type) || "perfume-beauty".equals(type) ? "dark" : "light");
		base.setTypography(new DesignConfig.Typography(
				arabic ? "Tajawal" : pair.heading(), arabic ? "Cairo" : pair.body(),
				600, -0.02, "normal", 16, 1.65, "balanced"));
		base.setShape(new DesignConfig.Shape(12, "hairline", "soft"));
		base.setLayout(new DesignConfig.Layout("comfortable", "standard", "line", "uniform"));
		base.setSurface(new DesignConfig.Surface("flat", "4:5", "zoom", "line"));
		base.setMotion("subtle");
		base.setComponents(new DesignConfig.Components(
				new DesignConfig.Button("rounded", "solid", "M", "lift", "normal"),
				new DesignConfig.ProductCard(1, true, true, true, true, false, "below"),
				"outlined", "rounded", "drawer", "header-1"));
		base.setSections(defaultSections());
		base.setContent(heroDefaults(type, language));
		return arabic ? base : applyStylePreset(base, STYLE_MAP.getOrDefault(type, "minimal"));
	}

	public DesignConfig.Content heroDefaults(String type, String language) {
		CatalogSeed seed = reference.catalogSeeds().get(type);
		if (seed == null) {
			seed = reference.catalogSeeds().get("general");
		}
		return new DesignConfig.Content(
				seed.hero().title().get(language), seed.hero().subtitle().get(language),
				seed.hero().cta().get(language), seed.hero().announcement().get(language));
	}
}
