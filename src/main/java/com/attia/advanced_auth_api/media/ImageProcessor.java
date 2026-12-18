package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Decodes an upload, checks it really is an image (magic bytes, not the declared type), applies the EXIF rotation,
 * and re-encodes it: that drops EXIF and any payload hidden in the file. SVG goes through {@link SvgSanitizer}.
 */
@Component
public class ImageProcessor {
	public static final List<Integer> VARIANT_WIDTHS = List.of(320, 800, 1600);
	private static final List<String> ALLOWED_DECLARED = List.of("image/png", "image/jpeg", "image/webp",
			"image/svg+xml", "image/gif");

	private final MediaProperties properties;
	private final SvgSanitizer svg;

	public ImageProcessor(MediaProperties properties, SvgSanitizer svg) {
		this.properties = properties;
		this.svg = svg;
	}

	/** One re-encoded file: {@code ext} is {@code png}, {@code jpg} or {@code svg}. */
	public record Encoded(byte[] data, String ext, String mime, int width, int height) {
	}

	public record Processed(Encoded original, Encoded sm, Encoded md, Encoded lg) {
	}

	/** The type recognised from the first bytes; {@code null} when it is not a supported image. */
	public static String sniff(byte[] b) {
		if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
			return "image/png";
		}
		if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) {
			return "image/jpeg";
		}
		if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
			return "image/gif";
		}
		if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W'
				&& b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
			return "image/webp";
		}
		String head = new String(b, 0, Math.min(b.length, 1024), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
		if (head.contains("<svg") && (head.stripLeading().startsWith("<") || head.startsWith("\ufeff"))) {
			return "image/svg+xml";
		}
		return null;
	}

	/**
	 * @param declared the Content-Type the client sent; refused when it is not an allowed image type
	 * @param cropSquare centre-crop to a square (logos)
	 */
	public Processed process(byte[] bytes, String declared, boolean cropSquare) {
		String declaredType = declared == null ? "" : declared.toLowerCase(Locale.ROOT).split(";")[0].trim();
		if (!ALLOWED_DECLARED.contains(declaredType)) {
			throw unsupported("Only PNG, JPEG, WebP, GIF and SVG images are accepted");
		}
		String sniffed = sniff(bytes);
		if (sniffed == null) {
			throw unsupported("The file is not a supported image");
		}
		if ("image/svg+xml".equals(sniffed)) {
			SvgSanitizer.Clean clean = svg.sanitize(bytes);
			Encoded original = new Encoded(clean.data(), "svg", "image/svg+xml", clean.width(), clean.height());
			return new Processed(original, original, original, original);
		}
		BufferedImage image = decode(bytes);
		if ("image/jpeg".equals(sniffed)) {
			image = applyOrientation(image, ExifOrientation.read(bytes));
		}
		if (image.getWidth() > properties.getMaxDimension() || image.getHeight() > properties.getMaxDimension()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST,
					"The image is larger than " + properties.getMaxDimension() + " px");
		}
		if (cropSquare) {
			int side = Math.min(image.getWidth(), image.getHeight());
			image = image.getSubimage((image.getWidth() - side) / 2, (image.getHeight() - side) / 2, side, side);
		}
		boolean alpha = image.getColorModel().hasAlpha();
		Encoded original = encode(image, alpha);
		return new Processed(original, resized(image, alpha, 0), resized(image, alpha, 1), resized(image, alpha, 2));
	}

	private Encoded resized(BufferedImage image, boolean alpha, int variant) {
		int target = VARIANT_WIDTHS.get(variant);
		if (image.getWidth() <= target) {
			return encode(image, alpha);
		}
		int height = Math.max(1, Math.round(image.getHeight() * (target / (float) image.getWidth())));
		BufferedImage scaled = new BufferedImage(target, height,
				alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		Graphics2D g = scaled.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(image, 0, 0, target, height, null);
		g.dispose();
		return encode(scaled, alpha);
	}

	private BufferedImage decode(byte[] bytes) {
		try {
			BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
			if (image == null) {
				throw unsupported("The image could not be decoded");
			}
			return image;
		} catch (IOException | RuntimeException ex) {
			if (ex instanceof ApiException api) {
				throw api;
			}
			throw unsupported("The image could not be decoded");
		}
	}

	private Encoded encode(BufferedImage source, boolean alpha) {
		BufferedImage image = source;
		if (!alpha && source.getType() != BufferedImage.TYPE_INT_RGB) {
			image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
			Graphics2D g = image.createGraphics();
			g.drawImage(source, 0, 0, null);
			g.dispose();
		}
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			if (alpha) {
				ImageIO.write(image, "png", out);
				return new Encoded(out.toByteArray(), "png", "image/png", image.getWidth(), image.getHeight());
			}
			Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
			ImageWriter writer = writers.next();
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(0.86f);
			try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
				writer.setOutput(stream);
				writer.write(null, new IIOImage(image, null, null), param);
			} finally {
				writer.dispose();
			}
			return new Encoded(out.toByteArray(), "jpg", "image/jpeg", image.getWidth(), image.getHeight());
		} catch (IOException ex) {
			throw new IllegalStateException("Could not encode the image", ex);
		}
	}

	/** EXIF orientation 1-8 (1 = as shot); phone photos are often stored sideways with tag 6 or 8. */
	static BufferedImage applyOrientation(BufferedImage image, int orientation) {
		if (orientation <= 1 || orientation > 8) {
			return image;
		}
		int w = image.getWidth();
		int h = image.getHeight();
		boolean swap = orientation >= 5;
		AffineTransform t = new AffineTransform();
		switch (orientation) {
			case 2 -> {
				t.scale(-1, 1);
				t.translate(-w, 0);
			}
			case 3 -> {
				t.translate(w, h);
				t.rotate(Math.PI);
			}
			case 4 -> {
				t.scale(1, -1);
				t.translate(0, -h);
			}
			case 5 -> {
				t.rotate(-Math.PI / 2);
				t.scale(-1, 1);
			}
			case 6 -> {
				t.translate(h, 0);
				t.rotate(Math.PI / 2);
			}
			case 7 -> {
				t.scale(-1, 1);
				t.translate(-h, 0);
				t.translate(0, w);
				t.rotate(3 * Math.PI / 2);
			}
			default -> {
				t.translate(0, w);
				t.rotate(3 * Math.PI / 2);
			}
		}
		BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h,
				image.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(image, t, null);
		g.dispose();
		return out;
	}

	private static ApiException unsupported(String message) {
		return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.UNSUPPORTED_MEDIA, message);
	}
}
