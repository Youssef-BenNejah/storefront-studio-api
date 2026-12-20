package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.media.MediaAssetDocument;
import com.attia.advanced_auth_api.media.MediaService;
import com.attia.advanced_auth_api.media.MediaStorage;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDtos.OtherDesign;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import lombok.Data;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** E-04 (palette from one colour or a logo) and E-06 (pairwise similarity of the caller's stores). */
@RestController
@RequestMapping("/api/v1/design")
public class DesignExtrasController {
	private static final Pattern HEX = Pattern.compile("^#?([\\da-fA-F]{3}|[\\da-fA-F]{6})$");

	private final StoreService storeService;
	private final UniquenessEngine uniqueness;
	private final MediaService media;
	private final MediaStorage storage;
	private final StoreAccessService access;

	public DesignExtrasController(StoreService storeService, UniquenessEngine uniqueness, MediaService media,
			MediaStorage storage, StoreAccessService access) {
		this.storeService = storeService;
		this.uniqueness = uniqueness;
		this.media = media;
		this.storage = storage;
		this.access = access;
	}

	@Data
	public static class DeriveRequest {
		private String color;
		private String logoAssetId;
		private Boolean dark;
	}

	public record DerivedPalette(String color, String source, PaletteTokens palette, boolean dark) {
	}

	@PostMapping("/derive-palette")
	public ResponseEntity<ApiResponse<DerivedPalette>> derive(@RequestBody DeriveRequest request,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		String color = request.getColor();
		String source = "color";
		if ((color == null || color.isBlank()) && request.getLogoAssetId() != null) {
			MediaAssetDocument asset = media.find(request.getLogoAssetId());
			access.require(asset.getStoreId(), user.getId(), StoreRole.SUPPORT);
			String path = asset.getMd() != null ? asset.getMd() : asset.getUrl();
			byte[] bytes = path == null || !path.startsWith("/media/") ? null
					: storage.get(path.substring("/media/".length())).orElse(null);
			color = bytes == null ? null : PaletteDeriver.dominantColor(bytes);
			if (color == null) {
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
						"No dominant colour could be read from that logo; pick a brand colour instead",
						List.of(new FieldIssue("logoAssetId", "has no saturated colour")));
			}
			source = "logo";
		}
		if (color == null || !HEX.matcher(color.trim()).matches()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"color: send a hex colour such as #a99cf4, or a logoAssetId",
					List.of(new FieldIssue("color", "must be a hex colour")));
		}
		String normal = color.trim().startsWith("#") ? color.trim() : "#" + color.trim();
		boolean dark = Boolean.TRUE.equals(request.getDark());
		PaletteTokens palette = PaletteDeriver.fromColor(normal, dark);
		return ResponseEntity.ok(ApiResponse.success("OK", new DerivedPalette(normal.toLowerCase(), source, palette,
				dark)));
	}

	public record Side(String storeId, String name) {
	}

	public record Pair(Side a, Side b, int similarity, int difference) {
	}

	@GetMapping("/similar")
	public ResponseEntity<ApiResponse<List<Pair>>> similar(
			@RequestParam(name = "storeId", required = false) String storeId, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		List<OtherDesign> all = storeService.designsOfUser(user.getId(), null);
		List<Pair> pairs = new ArrayList<>();
		for (int i = 0; i < all.size(); i++) {
			for (int j = i + 1; j < all.size(); j++) {
				OtherDesign a = all.get(i);
				OtherDesign b = all.get(j);
				if (storeId != null && !storeId.equals(a.storeId()) && !storeId.equals(b.storeId())) {
					continue;
				}
				int diff = uniqueness.score(a.design(), b.design());
				pairs.add(new Pair(new Side(a.storeId(), a.name()), new Side(b.storeId(), b.name()), 100 - diff,
						diff));
			}
		}
		pairs.sort((x, y) -> Integer.compare(y.similarity(), x.similarity()));
		return ResponseEntity.ok(ApiResponse.success("OK", pairs));
	}
}
