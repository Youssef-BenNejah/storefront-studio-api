package com.attia.advanced_auth_api.notification;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.notification.NotificationService.NotificationList;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** S-01 … S-04 (BACKEND-API.md section 5.S): the bell and the live "new order" stream. */
@RestController
@RequestMapping("/api/v1/stores/{storeId}/notifications")
public class NotificationController {
	private final NotificationService notifications;
	private final NotificationHub hub;
	private final StoreAccessService access;

	public NotificationController(NotificationService notifications, NotificationHub hub, StoreAccessService access) {
		this.notifications = notifications;
		this.hub = hub;
		this.access = access;
	}

	@GetMapping
	public ResponseEntity<ApiResponse<NotificationList>> list(@PathVariable String storeId,
			@RequestParam(name = "unread", defaultValue = "false") boolean unread,
			@RequestParam(name = "limit", defaultValue = "20") int limit, Authentication authentication) {
		access.require(storeId, userId(authentication), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", notifications.list(storeId, unread, limit)));
	}

	@PostMapping("/{id}/read")
	public ResponseEntity<Void> read(@PathVariable String storeId, @PathVariable String id,
			Authentication authentication) {
		access.require(storeId, userId(authentication), StoreRole.SUPPORT);
		if (!notifications.markRead(storeId, id)) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Notification not found");
		}
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/read-all")
	public ResponseEntity<ApiResponse<Map<String, Long>>> readAll(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, userId(authentication), StoreRole.SUPPORT);
		return ResponseEntity.ok(ApiResponse.success("OK", Map.of("marked", notifications.markAllRead(storeId))));
	}

	/** Server-sent events. The browser's EventSource cannot send a bearer token, so clients use fetch streaming. */
	@GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public ResponseEntity<SseEmitter> stream(@PathVariable String storeId, Authentication authentication) {
		access.require(storeId, userId(authentication), StoreRole.SUPPORT);
		return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
				.header("X-Accel-Buffering", "no").body(hub.subscribe(storeId));
	}

	private static String userId(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}
}
