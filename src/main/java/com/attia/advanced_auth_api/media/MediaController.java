package com.attia.advanced_auth_api.media;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.media.MediaDtos.FromUrlRequest;
import com.attia.advanced_auth_api.media.MediaDtos.MediaView;
import com.attia.advanced_auth_api.media.MediaDtos.PatchRequest;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** J-01, J-04, J-06, J-07, J-08 (BACKEND-API.md section 5.J). */
@RestController
@RequestMapping("/api/v1")
public class MediaController {
	private final MediaService media;
	private final StoreAccessService access;
	private final MediaBackfillService backfill;

	public MediaController(MediaService media, StoreAccessService access, MediaBackfillService backfill) {
		this.media = media;
		this.access = access;
		this.backfill = backfill;
	}

	/**
	 * Gives images stored before responsive sizes their widths and placeholder; with {@code importRemote} also
	 * downloads product photos that are only a remote URL. Call again while {@code remaining} is above 0.
	 */
	@PostMapping("/stores/{storeId}/media/backfill")
	public ResponseEntity<ApiResponse<MediaBackfillService.Result>> backfill(@PathVariable String storeId,
			@RequestParam(name = "importRemote", defaultValue = "false") boolean importRemote,
			@RequestParam(name = "limit", defaultValue = "100") int limit, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.OWNER);
		return ResponseEntity.ok(ApiResponse.success("OK", backfill.run(storeId, user.getId(), importRemote, limit,
				ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping(path = "/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ApiResponse<MediaView>> upload(
			@RequestParam("file") MultipartFile file,
			@RequestParam("storeId") String storeId,
			@RequestParam(name = "kind", required = false) String kind,
			@RequestParam(name = "alt", required = false) String alt,
			@RequestParam(name = "cropSquare", defaultValue = "false") boolean cropSquare,
			Authentication authentication, HttpServletRequest http) throws IOException {
		AuthenticatedUser user = user(authentication);
		access.require(storeId, user.getId(), StoreRole.MANAGER);
		if (file.getSize() > 5L * 1024 * 1024) {
			throw MediaService.tooLarge();
		}
		MediaView view = media.upload(storeId, user.getId(), file.getBytes(), file.getContentType(),
				file.getOriginalFilename(), kind, alt, cropSquare, ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Image uploaded", view));
	}

	/** J-02 */
	@PostMapping("/media/presign")
	public ResponseEntity<ApiResponse<MediaService.Presigned>> presign(@RequestBody MediaDtos.PresignRequest request,
			Authentication authentication) {
		AuthenticatedUser user = user(authentication);
		if (request.getStoreId() == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "storeId: is required");
		}
		access.require(request.getStoreId(), user.getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", media.presign(request.getStoreId(), user.getId(),
				request.getFilename(), request.getMime(), request.getBytes(), request.getKind())));
	}

	/** The signed PUT target of J-02: the token is the credential. */
	@org.springframework.web.bind.annotation.PutMapping("/media/uploads/{assetId}")
	public ResponseEntity<Void> acceptUpload(@PathVariable String assetId, @RequestParam("token") String token,
			@RequestBody byte[] body) {
		media.acceptUpload(assetId, token, body);
		return ResponseEntity.noContent().build();
	}

	/** J-03 */
	@PostMapping("/media/{assetId}/confirm")
	public ResponseEntity<ApiResponse<MediaView>> confirm(@PathVariable String assetId,
			@RequestBody MediaDtos.ConfirmRequest request, Authentication authentication,
			HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		if (request.getStoreId() == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "storeId: is required");
		}
		access.require(request.getStoreId(), user.getId(), StoreRole.MANAGER);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Image uploaded",
				media.confirm(assetId, request.getStoreId(), user.getId(), request.getAlt(), ip(http),
						http.getHeader(HttpHeaders.USER_AGENT))));
	}

	/** J-05 */
	@GetMapping("/media/{assetId}")
	public ResponseEntity<ApiResponse<MediaView>> one(@PathVariable String assetId) {
		return ResponseEntity.ok(ApiResponse.success("OK", media.publicView(assetId)));
	}

	@PostMapping("/media/from-url")
	public ResponseEntity<ApiResponse<MediaView>> fromUrl(@RequestBody FromUrlRequest request,
			Authentication authentication, HttpServletRequest http) {
		AuthenticatedUser user = user(authentication);
		if (request.getStoreId() == null || request.getUrl() == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "storeId and url are required");
		}
		access.require(request.getStoreId(), user.getId(), StoreRole.MANAGER);
		MediaView view = media.importUrl(request.getStoreId(), user.getId(), request.getUrl(), request.getKind(),
				request.getAlt(), ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Image imported", view));
	}

	@GetMapping("/stores/{storeId}/media")
	public ResponseEntity<ApiResponse<PageResponse<MediaView>>> list(@PathVariable String storeId,
			@RequestParam(name = "kind", required = false) String kind,
			@RequestParam(name = "q", required = false) String q, PageRequestParams params,
			Authentication authentication) {
		access.require(storeId, user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK",
				PageResponse.of(media.list(storeId, kind, q, params.toPageable()))));
	}

	@PatchMapping("/media/{assetId}")
	public ResponseEntity<ApiResponse<MediaView>> patch(@PathVariable String assetId,
			@RequestBody PatchRequest request, Authentication authentication) {
		MediaAssetDocument asset = media.find(assetId);
		access.require(asset.getStoreId(), user(authentication).getId(), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("Image updated", media.updateAlt(asset, request.getAlt())));
	}

	@DeleteMapping("/media/{assetId}")
	public ResponseEntity<Void> delete(@PathVariable String assetId,
			@RequestParam(name = "force", defaultValue = "false") boolean force, Authentication authentication,
			HttpServletRequest http) {
		MediaAssetDocument asset = media.find(assetId);
		AuthenticatedUser user = user(authentication);
		access.require(asset.getStoreId(), user.getId(), StoreRole.MANAGER);
		media.delete(asset, force, user.getId(), ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	private static AuthenticatedUser user(Authentication authentication) {
		return (AuthenticatedUser) authentication.getPrincipal();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
