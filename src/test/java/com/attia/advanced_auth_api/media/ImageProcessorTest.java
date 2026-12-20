package com.attia.advanced_auth_api.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.attia.advanced_auth_api.exception.ApiException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ImageProcessorTest {
	private final ImageProcessor processor = new ImageProcessor(new MediaProperties(), new SvgSanitizer());

	private static byte[] image(String format, int width, int height, int type) throws Exception {
		BufferedImage img = new BufferedImage(width, height, type);
		for (int x = 0; x < width; x++) {
			img.setRGB(x, 0, 0xffff0000);
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(img, format, out);
		return out.toByteArray();
	}

	@Test
	void sniffsTheRealTypeFromTheFirstBytes() throws Exception {
		assertThat(ImageProcessor.sniff(image("png", 4, 4, BufferedImage.TYPE_INT_ARGB))).isEqualTo("image/png");
		assertThat(ImageProcessor.sniff(image("jpeg", 4, 4, BufferedImage.TYPE_INT_RGB))).isEqualTo("image/jpeg");
		assertThat(ImageProcessor.sniff(image("gif", 4, 4, BufferedImage.TYPE_INT_RGB))).isEqualTo("image/gif");
		assertThat(ImageProcessor.sniff("<svg xmlns='x'/>".getBytes(StandardCharsets.UTF_8)))
				.isEqualTo("image/svg+xml");
		assertThat(ImageProcessor.sniff("<html><script>".getBytes(StandardCharsets.UTF_8))).isNull();
		assertThat(ImageProcessor.sniff(new byte[] {1, 2})).isNull();
	}

	@Test
	void opaqueImagesBecomeJpegAndTransparentOnesPng() throws Exception {
		assertThat(processor.process(image("png", 100, 50, BufferedImage.TYPE_INT_RGB), "image/png", false)
				.original().ext()).isEqualTo("jpg");
		assertThat(processor.process(image("png", 100, 50, BufferedImage.TYPE_INT_ARGB), "image/png", false)
				.original().ext()).isEqualTo("png");
	}

	@Test
	void variantsNeverUpscaleAndKeepTheRatio() throws Exception {
		ImageProcessor.Processed p = processor.process(image("png", 2000, 1000, BufferedImage.TYPE_INT_RGB),
				"image/png", false);
		assertThat(p.sm().width()).isEqualTo(320);
		assertThat(p.sm().height()).isEqualTo(160);
		assertThat(p.md().width()).isEqualTo(960);
		assertThat(p.lg().width()).isEqualTo(1920);
		assertThat(p.variants().stream().map(ImageProcessor.Encoded::width).toList())
				.containsExactly(320, 640, 960, 1280, 1920);
		ImageProcessor.Processed small = processor.process(image("png", 100, 40, BufferedImage.TYPE_INT_RGB),
				"image/png", false);
		assertThat(small.lg().width()).isEqualTo(100);
		assertThat(small.variants()).hasSize(1);
		assertThat(small.placeholder()).startsWith("data:image/jpeg;base64,");
	}

	@Test
	void rejectsTheWrongDeclaredTypeAndFakeImages() throws Exception {
		assertThatThrownBy(() -> processor.process(image("png", 4, 4, BufferedImage.TYPE_INT_RGB), "text/plain",
				false)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> processor.process("hello".getBytes(StandardCharsets.UTF_8), "image/png", false))
				.isInstanceOf(ApiException.class);
		byte[] truncated = image("png", 50, 50, BufferedImage.TYPE_INT_RGB);
		byte[] cut = java.util.Arrays.copyOf(truncated, 40);
		assertThatThrownBy(() -> processor.process(cut, "image/png", false)).isInstanceOf(ApiException.class);
	}

	@Test
	void exifOrientationSwapsSidewaysPhotos() {
		BufferedImage wide = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
		assertThat(ImageProcessor.applyOrientation(wide, 1)).isSameAs(wide);
		for (int orientation : new int[] {5, 6, 7, 8}) {
			BufferedImage out = ImageProcessor.applyOrientation(wide, orientation);
			assertThat(out.getWidth()).as("o" + orientation).isEqualTo(20);
			assertThat(out.getHeight()).isEqualTo(40);
		}
		for (int orientation : new int[] {2, 3, 4}) {
			assertThat(ImageProcessor.applyOrientation(wide, orientation).getWidth()).isEqualTo(40);
		}
	}

	@Test
	void readsTheOrientationTagFromAJpegExifBlock() {
		// SOI, APP1 "Exif", little-endian TIFF, one IFD0 entry: orientation (0x0112) = 6
		byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe1, 0x00, 0x22, 'E', 'x', 'i', 'f', 0, 0,
				'I', 'I', 0x2a, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0, 0, 0};
		assertThat(ExifOrientation.read(jpeg)).isEqualTo(6);
		assertThat(ExifOrientation.read(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xda, 0, 2}))
				.isEqualTo(1);
	}
}
