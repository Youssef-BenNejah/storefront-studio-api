package com.attia.advanced_auth_api.design;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Port of {@code lib/design/contrast.ts} plus the colour helpers of {@code lib/design/derive.ts}. */
public final class ContrastMath {
	private static final Pattern HEX6 = Pattern.compile("^[\\da-fA-F]{6}$");

	private ContrastMath() {
	}

	private static double channel(int value) {
		double normalized = value / 255.0;
		return normalized <= 0.03928 ? normalized / 12.92 : Math.pow((normalized + 0.055) / 1.055, 2.4);
	}

	private static String expand(String hex) {
		String clean = hex.replace("#", "");
		if (clean.length() == 3) {
			StringBuilder sb = new StringBuilder();
			for (char c : clean.toCharArray()) {
				sb.append(c).append(c);
			}
			return sb.toString();
		}
		return clean;
	}

	public static boolean isHex6(String value) {
		return value != null && value.matches("^#[\\da-fA-F]{6}$");
	}

	public static double luminance(String hex) {
		String expanded = expand(hex == null ? "" : hex);
		if (!HEX6.matcher(expanded).matches()) {
			return 0;
		}
		double r = channel(Integer.parseInt(expanded.substring(0, 2), 16));
		double g = channel(Integer.parseInt(expanded.substring(2, 4), 16));
		double b = channel(Integer.parseInt(expanded.substring(4, 6), 16));
		return 0.2126 * r + 0.7152 * g + 0.0722 * b;
	}

	public static double contrastRatio(String first, String second) {
		double a = luminance(first);
		double b = luminance(second);
		return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
	}

	public static boolean passesAA(String first, String second) {
		return contrastRatio(first, second) >= 4.5;
	}

	public static String readableContrast(String background) {
		return contrastRatio(background, "#ffffff") >= 4.5 ? "#ffffff" : "#111111";
	}

	public static String fixContrast(String foreground, String background) {
		if (passesAA(foreground, background)) {
			return foreground;
		}
		List<String> candidates = new ArrayList<>(List.of("#111111", "#ffffff", "#171717", "#f8f8f8"));
		candidates.sort((a, b) -> Double.compare(contrastRatio(b, background), contrastRatio(a, background)));
		return candidates.get(0);
	}

	/** Hue in degrees (0-360) used by the uniqueness score. */
	public static double hexHue(String hex) {
		String value = hex == null ? "" : hex.replace("#", "");
		if (!HEX6.matcher(value).matches()) {
			return 0;
		}
		double r = Integer.parseInt(value.substring(0, 2), 16) / 255.0;
		double g = Integer.parseInt(value.substring(2, 4), 16) / 255.0;
		double b = Integer.parseInt(value.substring(4, 6), 16) / 255.0;
		double max = Math.max(r, Math.max(g, b));
		double min = Math.min(r, Math.min(g, b));
		if (max == min) {
			return 0;
		}
		double d = max - min;
		double h;
		if (max == r) {
			h = (g - b) / d + (g < b ? 6 : 0);
		} else if (max == g) {
			h = (b - r) / d + 2;
		} else {
			h = (r - g) / d + 4;
		}
		return h * 60;
	}

	private static int clamp(double n) {
		return (int) Math.max(0, Math.min(255, Math.round(n)));
	}

	public static int[] hexToRgb(String hex) {
		String full = expand(hex);
		int[] out = new int[3];
		for (int i = 0; i < 3; i++) {
			try {
				out[i] = Integer.parseInt(full.substring(i * 2, i * 2 + 2), 16);
			} catch (RuntimeException ex) {
				out[i] = 0;
			}
		}
		return out;
	}

	public static String rgbToHex(double r, double g, double b) {
		return String.format("#%02x%02x%02x", clamp(r), clamp(g), clamp(b));
	}

	public static String mix(String a, String b, double t) {
		int[] x = hexToRgb(a);
		int[] y = hexToRgb(b);
		return rgbToHex(x[0] + (y[0] - x[0]) * t, x[1] + (y[1] - x[1]) * t, x[2] + (y[2] - x[2]) * t);
	}

	/** @return {h (0-360), s, l} */
	public static double[] rgbToHsl(int r, int g, int b) {
		double rr = r / 255.0;
		double gg = g / 255.0;
		double bb = b / 255.0;
		double max = Math.max(rr, Math.max(gg, bb));
		double min = Math.min(rr, Math.min(gg, bb));
		double l = (max + min) / 2;
		if (max == min) {
			return new double[] {0, 0, l};
		}
		double d = max - min;
		double s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
		double h;
		if (max == rr) {
			h = (gg - bb) / d + (gg < bb ? 6 : 0);
		} else if (max == gg) {
			h = (bb - rr) / d + 2;
		} else {
			h = (rr - gg) / d + 4;
		}
		return new double[] {h * 60, s, l};
	}

	public static String hslToHex(double h, double s, double l) {
		double a = s * Math.min(l, 1 - l);
		double[] rgb = new double[3];
		int[] offsets = {0, 8, 4};
		for (int i = 0; i < 3; i++) {
			double k = (offsets[i] + h / 30) % 12;
			rgb[i] = (l - a * Math.max(-1, Math.min(k - 3, Math.min(9 - k, 1)))) * 255;
		}
		return rgbToHex(rgb[0], rgb[1], rgb[2]);
	}
}
