package com.attia.advanced_auth_api.design;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDtos.OtherDesign;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreService;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import lombok.Data;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** E-01 … E-03: the design engine (BACKEND-API.md section 5.E). */
@RestController
@RequestMapping("/api/v1/design")
public class DesignController {
	private final SurpriseEngine surprise;
	private final UniquenessEngine uniqueness;
	private final DesignValidator validator;
	private final StoreService storeService;
	private final DesignAdminService designAdmin;
	private final StoreAccessService access;

	public DesignController(SurpriseEngine surprise, UniquenessEngine uniqueness, DesignValidator validator,
			StoreService storeService, DesignAdminService designAdmin, StoreAccessService access) {
		this.designAdmin = designAdmin;
		this.access = access;
		this.surprise = surprise;
		this.uniqueness = uniqueness;
		this.validator = validator;
		this.storeService = storeService;
	}

	@Data
	public static class SurpriseRequest {
		private DesignConfig design;
		private Long seed;
		private String scope;
		private List<String> locked;
		private String darkMode;
		private List<String> compareWithStoreIds;
	}

	public record SurpriseResponse(DesignConfig design, long seed) {
	}

	/** Deterministic for a given {@code (design, seed, scope, locked, compareWithStoreIds)}. */
	@PostMapping("/surprise")
	public ResponseEntity<ApiResponse<SurpriseResponse>> surprise(@RequestBody SurpriseRequest request,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		requireDesign(request.getDesign());
		String scope = request.getScope() == null ? "all" : request.getScope();
		if (!SurpriseEngine.SCOPES.contains(scope)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Unknown scope: " + scope,
					List.of(new FieldIssue("scope", "must be one of " + SurpriseEngine.SCOPES.stream().sorted()
							.toList())));
		}
		long seed = request.getSeed() != null ? request.getSeed() : ThreadLocalRandom.current().nextLong(1, 99999);
		List<DesignConfig> others = request.getCompareWithStoreIds() == null ? List.of()
				: storeService.designsOfUser(user.getId(), request.getCompareWithStoreIds()).stream()
						.map(OtherDesign::design).toList();
		DesignConfig input = request.getDesign();
		boolean arabic = input.getTypography() != null && ("Tajawal".equals(input.getTypography().getHeadingFont())
				|| "Cairo".equals(input.getTypography().getHeadingFont()));
		DesignConfig result = surprise.surprise(input, seed, scope, others, arabic);
		restoreLocked(result, input, request.getLocked());
		if (request.getDarkMode() != null) {
			result.setDarkMode(request.getDarkMode());
		}
		return ResponseEntity.ok(ApiResponse.success("OK", new SurpriseResponse(result, seed)));
	}

	/** Puts back the parts of the design the caller asked to keep. */
	private void restoreLocked(DesignConfig result, DesignConfig original, List<String> locked) {
		if (locked == null) {
			return;
		}
		for (String part : locked) {
			switch (part) {
				case "palette" -> result.setPalette(original.getPalette().copy());
				case "typography" -> result.setTypography(original.copy().getTypography());
				case "shape" -> result.setShape(original.copy().getShape());
				case "surface" -> result.setSurface(original.copy().getSurface());
				case "motion" -> result.setMotion(original.getMotion());
				case "layout" -> {
					result.setLayout(original.copy().getLayout());
					result.setSections(original.copy().getSections());
					result.getComponents().setNav(original.getComponents().getNav());
				}
				case "components" -> result.setComponents(original.copy().getComponents());
				case "content" -> result.setContent(original.copy().getContent());
				default -> throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
						"Unknown locked part: " + part, List.of(new FieldIssue("locked", "unknown part " + part)));
			}
		}
	}

	@Data
	public static class UniquenessRequest {
		private DesignConfig design;
		private List<String> compareWithStoreIds;
	}

	public record MostSimilar(String storeId, String name, int similarity) {
	}

	public record UniquenessResponse(int score, List<UniquenessEngine.Factor> breakdown, MostSimilar mostSimilar,
			List<String> warnings) {
	}

	/** Authoritative uniqueness score against the caller's stores (or the listed ones). */
	@PostMapping("/uniqueness")
	public ResponseEntity<ApiResponse<UniquenessResponse>> uniqueness(@RequestBody UniquenessRequest request,
			Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		requireDesign(request.getDesign());
		List<OtherDesign> others = storeService.designsOfUser(user.getId(), request.getCompareWithStoreIds());
		if (others.isEmpty()) {
			return ResponseEntity.ok(ApiResponse.success("OK",
					new UniquenessResponse(100, List.of(), null, List.of())));
		}
		OtherDesign closest = others.stream().min(Comparator.comparingInt(
				o -> uniqueness.score(request.getDesign(), o.design()))).orElseThrow();
		UniquenessEngine.Comparison comparison = uniqueness.compare(request.getDesign(), closest.design());
		List<String> warnings = new ArrayList<>();
		if (comparison.score() < 60) {
			warnings.add("This design is very close to \"" + closest.name() + "\". Change the layout, "
					+ "typography or palette to stand out.");
		}
		return ResponseEntity.ok(ApiResponse.success("OK", new UniquenessResponse(comparison.score(),
				comparison.breakdown(), new MostSimilar(closest.storeId(), closest.name(),
						100 - comparison.score()), warnings)));
	}

	public record ValidateResponse(boolean valid, List<FieldIssue> errors, List<FieldIssue> warnings) {
	}

	/** E-05: the full {@code DesignConfig} schema check; never throws for a bad design, it reports. */
	@PostMapping("/validate")
	public ResponseEntity<ApiResponse<ValidateResponse>> validate(@RequestBody DesignConfig design) {
		DesignValidator.Result result = validator.validate(design);
		List<FieldIssue> errors = new ArrayList<>(result.errors());
		if (design != null && design.getPalette() != null) {
			errors.addAll(validator.contrastFailures(design.getPalette()));
		}
		return ResponseEntity.ok(ApiResponse.success("OK", new ValidateResponse(errors.isEmpty(), errors,
				result.warnings())));
	}

	@Data
	public static class PreviewTokenRequest {
		private String storeId;
		private String designId;
		private Integer version;
	}

	/** E-07: a signed, one-hour link for the public storefront to render an unpublished design. */
	@PostMapping("/preview-token")
	public ResponseEntity<ApiResponse<DesignAdminService.PreviewToken>> previewToken(
			@RequestBody PreviewTokenRequest request, Authentication authentication) {
		AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
		var granted = access.require(request.getStoreId(), user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", designAdmin.previewToken(granted.store(),
				request.getVersion(), request.getDesignId())));
	}

	@Data
	public static class ContrastRequest {
		private PaletteTokens palette;
	}

	public record ContrastPair(String foreground, String background, String foregroundColor, String backgroundColor,
			double ratio, boolean aa, boolean aaLarge, boolean aaa) {
	}

	public record ContrastResponse(List<ContrastPair> pairs, boolean allAaPass) {
	}

	@PostMapping("/contrast")
	public ResponseEntity<ApiResponse<ContrastResponse>> contrast(@RequestBody ContrastRequest request) {
		PaletteTokens p = request.getPalette();
		if (p == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "palette: is required",
					List.of(new FieldIssue("palette", "is required")));
		}
		List<FieldIssue> errors = new ArrayList<>();
		String[][] required = {{"background", p.getBackground()}, {"surface", p.getSurface()},
				{"surfaceAlt", p.getSurfaceAlt()}, {"text", p.getText()}, {"textMuted", p.getTextMuted()},
				{"primary", p.getPrimary()}, {"primaryContrast", p.getPrimaryContrast()},
				{"secondary", p.getSecondary()}, {"accent", p.getAccent()}};
		for (String[] token : required) {
			if (!ContrastMath.isHex6(token[1])) {
				errors.add(new FieldIssue("palette." + token[0], "must be a #rrggbb colour"));
			}
		}
		if (!errors.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					errors.get(0).field() + ": " + errors.get(0).message(), errors);
		}
		List<ContrastPair> pairs = new ArrayList<>();
		pairs.add(pair("text", p.getText(), "background", p.getBackground()));
		pairs.add(pair("textMuted", p.getTextMuted(), "background", p.getBackground()));
		pairs.add(pair("text", p.getText(), "surface", p.getSurface()));
		pairs.add(pair("textMuted", p.getTextMuted(), "surface", p.getSurface()));
		pairs.add(pair("text", p.getText(), "surfaceAlt", p.getSurfaceAlt()));
		pairs.add(pair("primaryContrast", p.getPrimaryContrast(), "primary", p.getPrimary()));
		pairs.add(pair("primary", p.getPrimary(), "background", p.getBackground()));
		pairs.add(pair("accent", p.getAccent(), "background", p.getBackground()));
		boolean allAaPass = pairs.get(0).aa() && pairs.get(1).aa() && pairs.get(5).aa();
		return ResponseEntity.ok(ApiResponse.success("OK", new ContrastResponse(pairs, allAaPass)));
	}

	private static ContrastPair pair(String fg, String fgColor, String bg, String bgColor) {
		double ratio = Math.round(ContrastMath.contrastRatio(fgColor, bgColor) * 100) / 100.0;
		return new ContrastPair(fg, bg, fgColor, bgColor, ratio, ratio >= 4.5, ratio >= 3.0, ratio >= 7.0);
	}

	private void requireDesign(DesignConfig design) {
		if (design == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "design: is required",
					List.of(new FieldIssue("design", "is required")));
		}
		DesignValidator.Result result = validator.validate(design);
		if (!result.valid()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					result.errors().get(0).field() + ": " + result.errors().get(0).message(), result.errors());
		}
	}
}
