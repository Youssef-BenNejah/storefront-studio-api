package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.reference.ReferenceData;
import com.attia.advanced_auth_api.reference.ReferenceModels.FontPair;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Port of {@code lib/random/surprise.ts}. The random call order matches the TypeScript code exactly, so a given
 * {@code (design, seed, scope)} produces the same design on the server and in the browser.
 */
@Component
public class SurpriseEngine {
	public static final Set<String> SCOPES = Set.of("palette", "typography", "style", "components", "layout", "all");
	private static final Set<String> SERIF_HEADINGS = Set.of("Playfair Display", "DM Serif Display",
			"Cormorant Garamond", "Fraunces", "Lora");
	private static final Map<String, Integer> MAX_VARIANT = Map.ofEntries(
			Map.entry("announcement", 3), Map.entry("header", 1), Map.entry("hero", 6), Map.entry("categories", 4),
			Map.entry("products", 4), Map.entry("promo", 3), Map.entry("story", 3), Map.entry("testimonials", 3),
			Map.entry("features", 3), Map.entry("instagram", 1), Map.entry("newsletter", 1), Map.entry("faq", 1),
			Map.entry("footer", 4));
	private static final Set<String> FIXED_SECTIONS = Set.of("announcement", "header", "hero", "footer");

	private final ReferenceData reference;
	private final DesignPresets presets;
	private final UniquenessEngine uniqueness;

	public SurpriseEngine(ReferenceData reference, DesignPresets presets, UniquenessEngine uniqueness) {
		this.reference = reference;
		this.presets = presets;
		this.uniqueness = uniqueness;
	}

	/** Cohesion rules: keeps randomised results tasteful and readable. */
	public DesignConfig enforceCohesion(DesignConfig input) {
		DesignConfig d = input.copy();
		PaletteTokens p = d.getPalette();
		boolean dark = ContrastMath.luminance(p.getBackground()) < 0.18;
		if (dark && "paper".equals(d.getSurface().getTexture())) {
			d.getSurface().setTexture("flat");
		}
		if ("brutalist".equals(d.getStylePreset())) {
			String border = d.getShape().getBorder();
			if ("none".equals(border) || "hairline".equals(border)) {
				d.getShape().setBorder("regular");
			}
			d.getShape().setRadius(Math.min(d.getShape().getRadius(), 4));
			if (!Set.of("offset", "none").contains(d.getShape().getShadow())) {
				d.getShape().setShadow("offset");
			}
		}
		if ("luxury".equals(d.getStylePreset())) {
			DesignConfig.Typography t = d.getTypography();
			if (!SERIF_HEADINGS.contains(t.getHeadingFont())) {
				t.setHeadingFont("Cormorant Garamond");
			}
			t.setHeadingCase("smallcaps".equals(t.getHeadingCase()) ? "smallcaps" : "uppercase");
			t.setHeadingTracking(Math.min(0.08, Math.max(0.02, t.getHeadingTracking())));
			d.getShape().setRadius(Math.min(d.getShape().getRadius(), 4));
			if (!"none".equals(d.getShape().getBorder())) {
				d.getShape().setBorder("hairline");
			}
			if ("compact".equals(d.getLayout().getDensity())) {
				d.getLayout().setDensity("spacious");
			}
		}
		if ("playful".equals(d.getStylePreset())) {
			d.getShape().setRadius(Math.max(d.getShape().getRadius(), 16));
			d.getComponents().getButton().setShape("pill");
			d.setMotion("expressive");
		}
		List<FontPair> fonts = reference.fontPairs();
		FontPair pair = fonts.stream().filter(f -> f.heading().equals(d.getTypography().getHeadingFont())
				&& f.body().equals(d.getTypography().getBodyFont())).findFirst().orElse(null);
		FontPair bodyAsHeading = fonts.stream().filter(f -> f.heading().equals(d.getTypography().getBodyFont()))
				.findFirst().orElse(null);
		if (pair != null && pair.display() && bodyAsHeading != null && bodyAsHeading.display()) {
			d.getTypography().setBodyFont("Inter");
		}
		if (!ContrastMath.passesAA(p.getText(), p.getBackground())) {
			p.setText(ContrastMath.fixContrast(p.getText(), p.getBackground()));
		}
		if (!ContrastMath.passesAA(p.getPrimaryContrast(), p.getPrimary())) {
			p.setPrimaryContrast(ContrastMath.readableContrast(p.getPrimary()));
		}
		if (!ContrastMath.passesAA(p.getTextMuted(), p.getBackground())) {
			p.setTextMuted(ContrastMath.fixContrast(p.getTextMuted(), p.getBackground()));
		}
		return d;
	}

	private <T> List<T> shuffle(Mulberry32 random, List<T> list) {
		List<T> a = new ArrayList<>(list);
		for (int i = a.size() - 1; i > 0; i--) {
			int j = (int) Math.floor(random.next() * (i + 1));
			Collections.swap(a, i, j);
		}
		return a;
	}

	private DesignConfig candidate(DesignConfig current, long seed, String scope, boolean arabic) {
		Mulberry32 r = new Mulberry32(seed);
		DesignConfig d = current.copy();
		d.setSeed(seed);
		boolean all = "all".equals(scope);
		if (all || "style".equals(scope)) {
			d = presets.applyStylePreset(d, r.pick(DesignPresets.PRESETS));
			d.getShape().setRadius(r.pick(d.getShape().getRadius(), 0.0, 4.0, 8.0, 12.0, 16.0, 24.0));
			d.getLayout().setContainer(r.pick("narrow", "standard", "wide", "full"));
			d.getSurface().setImageShape(r.pick("square", "4:5", "3:4", "16:9", "arch", "blob", "circle"));
			d.getSurface().setImageHover(r.pick("none", "zoom", "swap", "tilt", "border"));
			d.getLayout().setDividers(r.pick("none", "line", "wave", "slant", "zigzag", "curve"));
			d.getSurface().setIcons(r.pick("line", "solid", "duotone"));
			d.getSurface().setTexture(r.pick("flat", "grain", "paper", "mesh", "dots"));
			d.getShape().setShadow(r.pick("none", "soft", "offset", "long", "glow", "neumorphic"));
			d.getShape().setBorder(r.pick("none", "hairline", "regular", "thick", "double"));
			d.getLayout().setDensity(r.pick("compact", "comfortable", "spacious", "airy"));
			d.setMotion(r.pick("none", "subtle", "expressive"));
		}
		if (all || "palette".equals(scope)) {
			d.setPalette(r.pick(reference.palettes()).tokens().copy());
		}
		if ((all || "typography".equals(scope)) && !arabic) {
			FontPair pair = r.pick(reference.fontPairs().stream().filter(f -> !f.arabic()).toList());
			DesignConfig.Typography t = d.getTypography();
			t.setHeadingFont(pair.heading());
			t.setBodyFont(pair.body());
			t.setHeadingWeight(r.pick(500, 600, 700, 800));
			t.setHeadingTracking(r.pick(-0.03, -0.01, 0.0, 0.02, 0.06));
			t.setHeadingCase(r.pick("normal", "normal", "uppercase", "smallcaps"));
			t.setScale(r.pick("compact", "balanced", "airy"));
		}
		if (all || "components".equals(scope)) {
			DesignConfig.Button button = new DesignConfig.Button();
			button.setShape(r.pick("rect", "rounded", "pill", "cut"));
			button.setFill(r.pick("solid", "outline", "ghost", "gradient", "underline", "offset3d"));
			button.setSize(r.pick("S", "M", "L"));
			button.setHover(r.pick("lift", "slide", "glow", "invert", "none"));
			button.setCaseStyle(r.pick("normal", "upper"));
			d.getComponents().setButton(button);
			DesignConfig.ProductCard card = d.getComponents().getProductCard();
			card.setVariant(r.pick(1, 2, 3, 4, 5, 6, 7, 8));
			card.setPricePosition(r.pick("below", "below", "overlay", "beside"));
			card.setSwatches(r.next() > 0.6);
			d.getComponents().setInput(r.pick("underline", "outlined", "filled", "floating"));
			d.getComponents().setBadge(r.pick("rounded", "square", "ribbon", "outlined"));
			d.getComponents().setCart(r.pick("drawer", "modal", "page"));
		}
		if (all || "layout".equals(scope)) {
			d.getComponents().setNav(r.pick("header-1", "header-2", "header-3", "header-4", "header-5"));
			d.getLayout().setGrid(r.pick("uniform", "masonry", "featured", "carousel"));
			List<DesignConfig.Section> varied = new ArrayList<>();
			for (DesignConfig.Section s : d.getSections()) {
				int max = MAX_VARIANT.getOrDefault(s.getId(), 1);
				varied.add(new DesignConfig.Section(s.getId(), s.isEnabled(), 1 + (int) Math.floor(r.next() * max)));
			}
			d.setSections(varied);
			List<DesignConfig.Section> movable = d.getSections().stream()
					.filter(s -> !FIXED_SECTIONS.contains(s.getId())).toList();
			List<DesignConfig.Section> ordered = new ArrayList<>();
			ordered.add(find(d, "announcement"));
			ordered.add(find(d, "header"));
			ordered.add(find(d, "hero"));
			ordered.addAll(shuffle(r, movable));
			ordered.add(find(d, "footer"));
			d.setSections(ordered);
		}
		return enforceCohesion(d);
	}

	private static DesignConfig.Section find(DesignConfig d, String id) {
		return d.getSections().stream().filter(s -> s.getId().equals(id)).findFirst().orElseThrow();
	}

	/** Tries up to 20 seeded candidates and returns the most unique one that stays cohesive. */
	public DesignConfig surprise(DesignConfig current, long seed, String scope, List<DesignConfig> others,
			boolean arabic) {
		DesignConfig best = candidate(current, seed, scope, arabic);
		int bestScore = uniqueness.computeUniqueness(best, others);
		for (int attempt = 1; attempt < 20; attempt++) {
			DesignConfig next = candidate(current, seed + attempt * 7919L, scope, arabic);
			int score = uniqueness.computeUniqueness(next, others);
			if (score > bestScore) {
				best = next;
				bestScore = score;
			}
		}
		best.setSeed(seed);
		return best;
	}
}
