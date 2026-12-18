package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.reference.ReferenceData;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Server-side equivalent of the frontend design schema (BACKEND-API.md section 8, "Design"). */
@Component
public class DesignValidator {
	private final ReferenceData reference;

	public DesignValidator(ReferenceData reference) {
		this.reference = reference;
	}

	public record Result(List<FieldIssue> errors, List<FieldIssue> warnings) {
		public boolean valid() {
			return errors.isEmpty();
		}
	}

	private Set<String> options(String key) {
		Set<String> out = new HashSet<>();
		reference.document("design-options").get(key).forEach(n -> out.add(n.asText()));
		return out;
	}

	private Set<String> nested(String parent, String key) {
		Set<String> out = new HashSet<>();
		reference.document("design-options").get(parent).get(key).forEach(n -> out.add(n.asText()));
		return out;
	}

	public Result validate(DesignConfig d) {
		List<FieldIssue> errors = new ArrayList<>();
		List<FieldIssue> warnings = new ArrayList<>();
		if (d == null) {
			errors.add(new FieldIssue("design", "is required"));
			return new Result(errors, warnings);
		}
		oneOf(errors, "design.stylePreset", d.getStylePreset(), new HashSet<>(DesignPresets.PRESETS));
		oneOf(errors, "design.darkMode", d.getDarkMode(), options("darkMode"));
		oneOf(errors, "design.motion", d.getMotion(), options("motion"));
		validatePalette(errors, d.getPalette());
		if (d.getTypography() == null || d.getShape() == null || d.getLayout() == null || d.getSurface() == null
				|| d.getComponents() == null || d.getComponents().getButton() == null
				|| d.getComponents().getProductCard() == null || d.getContent() == null) {
			errors.add(new FieldIssue("design", "typography, shape, layout, surface, components and content "
					+ "are required"));
			return new Result(errors, warnings);
		}
		DesignConfig.Typography t = d.getTypography();
		notBlank(errors, "design.typography.headingFont", t.getHeadingFont(), 60);
		notBlank(errors, "design.typography.bodyFont", t.getBodyFont(), 60);
		oneOf(errors, "design.typography.headingWeight", String.valueOf(t.getHeadingWeight()),
				options("headingWeights"));
		oneOf(errors, "design.typography.headingCase", t.getHeadingCase(), options("headingCase"));
		oneOf(errors, "design.typography.baseSize", String.valueOf(t.getBaseSize()), options("baseSizes"));
		oneOf(errors, "design.typography.scale", t.getScale(), options("scale"));
		range(errors, "design.typography.lineHeight", t.getLineHeight(), 1.2, 1.9);
		range(errors, "design.typography.headingTracking", t.getHeadingTracking(), -0.1, 0.2);
		range(errors, "design.shape.radius", d.getShape().getRadius(), 0, 40);
		oneOf(errors, "design.shape.border", d.getShape().getBorder(), options("borders"));
		oneOf(errors, "design.shape.shadow", d.getShape().getShadow(), options("shadows"));
		oneOf(errors, "design.layout.density", d.getLayout().getDensity(), options("density"));
		oneOf(errors, "design.layout.container", d.getLayout().getContainer(), options("container"));
		oneOf(errors, "design.layout.dividers", d.getLayout().getDividers(), options("dividers"));
		oneOf(errors, "design.layout.grid", d.getLayout().getGrid(), options("grids"));
		oneOf(errors, "design.surface.texture", d.getSurface().getTexture(), options("textures"));
		oneOf(errors, "design.surface.imageShape", d.getSurface().getImageShape(), options("imageShapes"));
		oneOf(errors, "design.surface.imageHover", d.getSurface().getImageHover(), options("imageHovers"));
		oneOf(errors, "design.surface.icons", d.getSurface().getIcons(), options("icons"));
		DesignConfig.Button b = d.getComponents().getButton();
		oneOf(errors, "design.components.button.shape", b.getShape(), nested("button", "shape"));
		oneOf(errors, "design.components.button.fill", b.getFill(), nested("button", "fill"));
		oneOf(errors, "design.components.button.size", b.getSize(), nested("button", "size"));
		oneOf(errors, "design.components.button.hover", b.getHover(), nested("button", "hover"));
		oneOf(errors, "design.components.button.case", b.getCaseStyle(), nested("button", "case"));
		DesignConfig.ProductCard card = d.getComponents().getProductCard();
		if (card.getVariant() < 1 || card.getVariant() > 8) {
			errors.add(new FieldIssue("design.components.productCard.variant", "must be between 1 and 8"));
		}
		oneOf(errors, "design.components.productCard.pricePosition", card.getPricePosition(),
				options("pricePositions"));
		oneOf(errors, "design.components.input", d.getComponents().getInput(), options("inputs"));
		oneOf(errors, "design.components.badge", d.getComponents().getBadge(), options("badges"));
		oneOf(errors, "design.components.cart", d.getComponents().getCart(), options("cartStyles"));
		oneOf(errors, "design.components.nav", d.getComponents().getNav(), options("headers"));
		validateSections(errors, d.getSections());
		notBlank(errors, "design.content.heroTitle", d.getContent().getHeroTitle(), 200);
		maxLen(errors, "design.content.heroSubtitle", d.getContent().getHeroSubtitle(), 500);
		maxLen(errors, "design.content.heroCta", d.getContent().getHeroCta(), 60);
		maxLen(errors, "design.content.announcement", d.getContent().getAnnouncement(), 200);
		if (d.getPalette() != null && ContrastMath.isHex6(d.getPalette().getText())
				&& ContrastMath.isHex6(d.getPalette().getBackground())) {
			if (!ContrastMath.passesAA(d.getPalette().getTextMuted(), d.getPalette().getBackground())) {
				warnings.add(new FieldIssue("design.palette.textMuted", "has less than 4.5:1 contrast on background"));
			}
		}
		return new Result(errors, warnings);
	}

	/** Contrast failures that block publishing (422 CONTRAST_FAILED). */
	public List<FieldIssue> contrastFailures(PaletteTokens p) {
		List<FieldIssue> out = new ArrayList<>();
		if (p == null || !ContrastMath.isHex6(p.getText()) || !ContrastMath.isHex6(p.getBackground())
				|| !ContrastMath.isHex6(p.getPrimary()) || !ContrastMath.isHex6(p.getPrimaryContrast())) {
			return out;
		}
		if (!ContrastMath.passesAA(p.getText(), p.getBackground())) {
			out.add(new FieldIssue("design.palette.text", "text on background must reach 4.5:1 contrast"));
		}
		if (!ContrastMath.passesAA(p.getPrimaryContrast(), p.getPrimary())) {
			out.add(new FieldIssue("design.palette.primaryContrast",
					"text on the primary colour must reach 4.5:1 contrast"));
		}
		return out;
	}

	private void validatePalette(List<FieldIssue> errors, PaletteTokens p) {
		if (p == null) {
			errors.add(new FieldIssue("design.palette", "is required"));
			return;
		}
		hex(errors, "background", p.getBackground());
		hex(errors, "surface", p.getSurface());
		hex(errors, "surfaceAlt", p.getSurfaceAlt());
		hex(errors, "text", p.getText());
		hex(errors, "textMuted", p.getTextMuted());
		hex(errors, "primary", p.getPrimary());
		hex(errors, "primaryContrast", p.getPrimaryContrast());
		hex(errors, "secondary", p.getSecondary());
		hex(errors, "accent", p.getAccent());
		hex(errors, "border", p.getBorder());
		hex(errors, "success", p.getSuccess());
		hex(errors, "warning", p.getWarning());
		hex(errors, "danger", p.getDanger());
	}

	private void validateSections(List<FieldIssue> errors, List<DesignConfig.Section> sections) {
		if (sections == null || sections.size() != DesignPresets.SECTION_IDS.size()) {
			errors.add(new FieldIssue("design.sections", "must contain each of the 13 sections exactly once"));
			return;
		}
		Set<String> seen = new HashSet<>();
		for (DesignConfig.Section s : sections) {
			if (s.getId() == null || !DesignPresets.SECTION_IDS.contains(s.getId()) || !seen.add(s.getId())) {
				errors.add(new FieldIssue("design.sections", "must contain each of the 13 sections exactly once"));
				return;
			}
			JsonNode meta = null;
			for (JsonNode n : reference.document("sections")) {
				if (n.get("id").asText().equals(s.getId())) {
					meta = n;
				}
			}
			int max = meta == null ? 1 : meta.get("variants").asInt();
			if (s.getVariant() < 1 || s.getVariant() > Math.max(max, 8)) {
				errors.add(new FieldIssue("design.sections." + s.getId() + ".variant", "is out of range"));
			}
		}
	}

	private static void hex(List<FieldIssue> errors, String name, String value) {
		if (!ContrastMath.isHex6(value)) {
			errors.add(new FieldIssue("design.palette." + name, "must be a #rrggbb colour"));
		}
	}

	private static void oneOf(List<FieldIssue> errors, String field, String value, Set<String> allowed) {
		if (value == null || !allowed.contains(value)) {
			errors.add(new FieldIssue(field, "must be one of " + allowed.stream().sorted().toList()));
		}
	}

	private static void range(List<FieldIssue> errors, String field, double value, double min, double max) {
		if (value < min || value > max) {
			errors.add(new FieldIssue(field, "must be between " + min + " and " + max));
		}
	}

	private static void notBlank(List<FieldIssue> errors, String field, String value, int max) {
		if (value == null || value.isBlank()) {
			errors.add(new FieldIssue(field, "must not be blank"));
		} else {
			maxLen(errors, field, value, max);
		}
	}

	private static void maxLen(List<FieldIssue> errors, String field, String value, int max) {
		if (value != null && value.length() > max) {
			errors.add(new FieldIssue(field, "must be at most " + max + " characters"));
		}
	}
}
