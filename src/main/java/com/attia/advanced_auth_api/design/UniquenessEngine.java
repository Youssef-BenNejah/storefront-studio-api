package com.attia.advanced_auth_api.design;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Port of {@code lib/uniqueness/compute.ts}, plus a per-factor breakdown for E-02. */
@Component
public class UniquenessEngine {
	/** Sum of all factor weights (the frontend divides by 86). */
	public static final int MAX_POINTS = 86;

	public record Factor(String factor, int weight, double delta) {
	}

	public record Comparison(int score, List<Factor> breakdown) {
	}

	public static int sectionVariant(DesignConfig design, String id, int max) {
		int variant = design.getSections().stream().filter(s -> s.getId().equals(id)).findFirst()
				.map(DesignConfig.Section::getVariant).orElse(1);
		return ((variant - 1) % max) + 1;
	}

	/** Difference score between two designs: 0 = identical, 100 = nothing in common. */
	public Comparison compare(DesignConfig a, DesignConfig b) {
		List<Factor> factors = new ArrayList<>();
		add(factors, "navigation", 8, !a.getComponents().getNav().equals(b.getComponents().getNav()));
		add(factors, "hero variant", 10, sectionVariant(a, "hero", 6) != sectionVariant(b, "hero", 6));
		add(factors, "product card", 10,
				a.getComponents().getProductCard().getVariant() != b.getComponents().getProductCard().getVariant());
		add(factors, "grid", 6, !a.getLayout().getGrid().equals(b.getLayout().getGrid()));
		add(factors, "footer", 4, sectionVariant(a, "footer", 4) != sectionVariant(b, "footer", 4));
		double hue = Math.abs(ContrastMath.hexHue(a.getPalette().getPrimary())
				- ContrastMath.hexHue(b.getPalette().getPrimary()));
		factors.add(new Factor("primary hue", 10, Math.min(hue, 360 - hue) / 180 * 10));
		add(factors, "typography", 8, !a.getTypography().getHeadingFont().equals(b.getTypography().getHeadingFont())
				|| !a.getTypography().getBodyFont().equals(b.getTypography().getBodyFont()));
		add(factors, "corner radius", 6, Math.floor(a.getShape().getRadius() / 8)
				!= Math.floor(b.getShape().getRadius() / 8));
		add(factors, "button fill", 4,
				!a.getComponents().getButton().getFill().equals(b.getComponents().getButton().getFill()));
		add(factors, "button shape", 4,
				!a.getComponents().getButton().getShape().equals(b.getComponents().getButton().getShape()));
		add(factors, "shadow", 4, !a.getShape().getShadow().equals(b.getShape().getShadow()));
		add(factors, "texture", 3, !a.getSurface().getTexture().equals(b.getSurface().getTexture()));
		add(factors, "density", 3, !a.getLayout().getDensity().equals(b.getLayout().getDensity()));
		add(factors, "section order", 8, !order(a, false).equals(order(b, false)));
		add(factors, "enabled sections", 6, !order(a, true).equals(order(b, true)));
		add(factors, "image shape", 4, !a.getSurface().getImageShape().equals(b.getSurface().getImageShape()));
		add(factors, "dividers", 3, !a.getLayout().getDividers().equals(b.getLayout().getDividers()));
		double value = factors.stream().mapToDouble(Factor::delta).sum();
		int score = (int) Math.min(100, Math.round(value / MAX_POINTS * 100));
		return new Comparison(score, factors);
	}

	public int score(DesignConfig a, DesignConfig b) {
		return compare(a, b).score();
	}

	/** 100 when there is nothing to compare with, otherwise the score against the most similar design. */
	public int computeUniqueness(DesignConfig config, List<DesignConfig> others) {
		if (others.isEmpty()) {
			return 100;
		}
		return others.stream().mapToInt(other -> score(config, other)).min().orElse(100);
	}

	private static String order(DesignConfig design, boolean enabledOnly) {
		return design.getSections().stream().filter(s -> !enabledOnly || s.isEnabled())
				.map(DesignConfig.Section::getId).collect(Collectors.joining("|"));
	}

	private static void add(List<Factor> factors, String name, int weight, boolean differs) {
		factors.add(new Factor(name, weight, differs ? weight : 0));
	}
}
