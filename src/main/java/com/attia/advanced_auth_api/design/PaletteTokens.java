package com.attia.advanced_auth_api.design;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The 13 colour tokens of a palette (all {@code #rrggbb}). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PaletteTokens {
	private String background;
	private String surface;
	private String surfaceAlt;
	private String text;
	private String textMuted;
	private String primary;
	private String primaryContrast;
	private String secondary;
	private String accent;
	private String border;
	private String success;
	private String warning;
	private String danger;

	public PaletteTokens copy() {
		return new PaletteTokens(background, surface, surfaceAlt, text, textMuted, primary, primaryContrast,
				secondary, accent, border, success, warning, danger);
	}
}
