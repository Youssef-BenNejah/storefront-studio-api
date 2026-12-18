package com.attia.advanced_auth_api.design;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Field;

/** Mirror of {@code DesignConfig} in {@code src/types/store.ts}. Enumerated values are kept as strings. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DesignConfig {
	private static final ObjectMapper COPIER = new ObjectMapper();

	private long seed;
	private String stylePreset;
	private PaletteTokens palette;
	private String darkMode;
	private Typography typography;
	private Shape shape;
	private Layout layout;
	private Surface surface;
	private String motion;
	private Components components;
	private List<Section> sections = new ArrayList<>();
	private Content content;

	/** Deep copy (the TypeScript code relies on {@code structuredClone}). */
	public DesignConfig copy() {
		return COPIER.convertValue(this, DesignConfig.class);
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Typography {
		private String headingFont;
		private String bodyFont;
		private int headingWeight;
		private double headingTracking;
		private String headingCase;
		private int baseSize;
		private double lineHeight;
		private String scale;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Shape {
		private double radius;
		private String border;
		private String shadow;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Layout {
		private String density;
		private String container;
		private String dividers;
		private String grid;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Surface {
		private String texture;
		private String imageShape;
		private String imageHover;
		private String icons;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Button {
		private String shape;
		private String fill;
		private String size;
		private String hover;
		@JsonProperty("case")
		@Field("case")
		private String caseStyle;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class ProductCard {
		private int variant;
		private boolean showRating;
		private boolean quickAdd;
		private boolean wishlist;
		private boolean badge;
		private boolean swatches;
		private String pricePosition;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Components {
		private Button button;
		private ProductCard productCard;
		private String input;
		private String badge;
		private String cart;
		private String nav;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Section {
		private String id;
		private boolean enabled;
		private int variant;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Content {
		private String heroTitle;
		private String heroSubtitle;
		private String heroCta;
		private String announcement;
	}
}
