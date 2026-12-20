package com.attia.advanced_auth_api.media;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public, cacheable files under {@code /media/**}. The ids in the path are unguessable ObjectIds and never change
 * content, so the files are served as immutable. SVG is served with a sandboxing CSP.
 */
@RestController
public class MediaFileController {
	private static final Pattern ID = Pattern.compile("[a-f0-9]{24}");
	private static final Pattern FILE = Pattern.compile("(sm|md|lg|w[0-9]{2,4})\\.(png|jpg|svg)");

	private final MediaStorage storage;

	public MediaFileController(MediaStorage storage) {
		this.storage = storage;
	}

	@GetMapping("/media/{storeId}/{assetId}/{file}")
	public ResponseEntity<byte[]> file(@PathVariable String storeId, @PathVariable String assetId,
			@PathVariable String file) {
		if (!ID.matcher(storeId).matches() || !ID.matcher(assetId).matches() || !FILE.matcher(file).matches()) {
			return ResponseEntity.notFound().build();
		}
		Optional<byte[]> data = storage.get(storeId + "/" + assetId + "/" + file);
		if (data.isEmpty()) {
			return ResponseEntity.notFound().build();
		}
		String ext = file.substring(file.lastIndexOf('.') + 1);
		MediaType type = switch (ext) {
			case "png" -> MediaType.IMAGE_PNG;
			case "jpg" -> MediaType.IMAGE_JPEG;
			default -> MediaType.parseMediaType("image/svg+xml");
		};
		ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(type)
				.cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
				.header("X-Content-Type-Options", "nosniff")
				.header("Cross-Origin-Resource-Policy", "cross-origin");
		if ("svg".equals(ext)) {
			response.header("Content-Security-Policy",
					"default-src 'none'; style-src 'unsafe-inline'; sandbox");
		}
		return response.body(data.get());
	}
}
