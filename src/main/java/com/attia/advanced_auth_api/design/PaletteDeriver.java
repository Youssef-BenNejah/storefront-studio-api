package com.attia.advanced_auth_api.design;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/** E-04: port of {@code paletteFromColor} and {@code dominantColor} from {@code lib/design/derive.ts}. */
public final class PaletteDeriver {
	private PaletteDeriver() {
	}

	public static PaletteTokens fromColor(String brand, boolean dark) {
		int[] rgb = ContrastMath.hexToRgb(brand);
		double[] hsl = ContrastMath.rgbToHsl(rgb[0], rgb[1], rgb[2]);
		double h = hsl[0];
		double s = hsl[1];
		double l = hsl[2];
		String normal = ContrastMath.rgbToHex(rgb[0], rgb[1], rgb[2]);
		String primary = l > 0.55 ? ContrastMath.hslToHex(h, Math.min(1, s), 0.38) : normal;
		String secondary = ContrastMath.hslToHex((h + 28) % 360, Math.min(s, 0.45), dark ? 0.3 : 0.82);
		String accent = ContrastMath.hslToHex((h + 180) % 360, Math.min(0.75, s + 0.1), 0.55);
		String background = dark ? ContrastMath.hslToHex(h, 0.2, 0.08) : ContrastMath.hslToHex(h, 0.35, 0.97);
		String text = dark ? ContrastMath.hslToHex(h, 0.2, 0.94) : ContrastMath.hslToHex(h, 0.3, 0.12);
		boolean darkBg = ContrastMath.luminance(background) < 0.2;
		PaletteTokens p = new PaletteTokens();
		p.setBackground(background);
		p.setSurface(ContrastMath.mix(background, "#ffffff", darkBg ? 0.05 : 0.6));
		p.setSurfaceAlt(ContrastMath.mix(background, secondary, 0.35));
		p.setText(ContrastMath.fixContrast(text, background));
		p.setTextMuted(ContrastMath.mix(p.getText(), background, 0.42));
		p.setPrimary(primary);
		p.setPrimaryContrast(ContrastMath.readableContrast(primary));
		p.setSecondary(secondary);
		p.setAccent(accent);
		p.setBorder(ContrastMath.mix(background, p.getText(), darkBg ? 0.2 : 0.12));
		p.setSuccess("#237a57");
		p.setWarning("#a15c08");
		p.setDanger("#b83a3a");
		return p;
	}

	/** The most common saturated colour of a raster image, or {@code null} (SVG, grey or unreadable images). */
	public static String dominantColor(byte[] image) {
		BufferedImage img;
		try {
			img = ImageIO.read(new ByteArrayInputStream(image));
		} catch (IOException ex) {
			return null;
		}
		if (img == null) {
			return null;
		}
		Map<Integer, long[]> buckets = new HashMap<>();
		int step = Math.max(1, Math.max(img.getWidth(), img.getHeight()) / 64);
		for (int y = 0; y < img.getHeight(); y += step) {
			for (int x = 0; x < img.getWidth(); x += step) {
				int argb = img.getRGB(x, y);
				if (((argb >>> 24) & 0xff) < 200) {
					continue;
				}
				int r = (argb >> 16) & 0xff;
				int g = (argb >> 8) & 0xff;
				int b = argb & 0xff;
				double[] hsl = ContrastMath.rgbToHsl(r, g, b);
				if (hsl[1] < 0.2 || hsl[2] < 0.12 || hsl[2] > 0.9) {
					continue;
				}
				long[] e = buckets.computeIfAbsent((r >> 5) << 6 | (g >> 5) << 3 | (b >> 5), k -> new long[4]);
				e[0]++;
				e[1] += r;
				e[2] += g;
				e[3] += b;
			}
		}
		return buckets.values().stream().max(java.util.Comparator.comparingLong(e -> e[0]))
				.map(e -> ContrastMath.rgbToHex((double) e[1] / e[0], (double) e[2] / e[0], (double) e[3] / e[0]))
				.orElse(null);
	}
}
