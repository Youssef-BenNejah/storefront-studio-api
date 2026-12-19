package com.attia.advanced_auth_api.team;

import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.SessionService;
import com.attia.advanced_auth_api.dto.SessionResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.team.TeamService.InvitationForUser;
import com.attia.advanced_auth_api.team.TeamService.MemberView;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import lombok.Data;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** R-10 … R-14, R-20, R-21 and B-04 … B-06 (BACKEND-API.md sections 5.R and 5.B). */
@RestController
@RequestMapping("/api/v1")
public class TeamController {
	private final TeamService team;
	private final StoreAccessService access;
	private final UserRepository users;
	private final SessionService sessions;
	private final MongoTemplate mongo;

	public TeamController(TeamService team, StoreAccessService access, UserRepository users,
			SessionService sessions, MongoTemplate mongo) {
		this.team = team;
		this.access = access;
		this.users = users;
		this.sessions = sessions;
		this.mongo = mongo;
	}

	@Data
	public static class InviteRequest {
		private String email;
		private String role;
	}

	@Data
	public static class RoleRequest {
		private String role;
	}

	@Data
	public static class RequiredRequest {
		private Boolean required;
	}

	public record SecurityView(boolean twoFactorRequired, boolean ownerTwoFactorEnabled,
			List<SessionResponse> sessions) {
	}

	// ------------------------------------------------------------------ team

	@GetMapping("/stores/{storeId}/team")
	public ResponseEntity<ApiResponse<List<MemberView>>> list(@PathVariable String storeId,
			Authentication authentication) {
		access.require(storeId, user(authentication), StoreRole.MANAGER);
		return ResponseEntity.ok(ApiResponse.success("OK", team.list(storeId)));
	}

	@PostMapping("/stores/{storeId}/team/invitations")
	public ResponseEntity<ApiResponse<MemberView>> invite(@PathVariable String storeId,
			@RequestBody InviteRequest request, Authentication authentication, HttpServletRequest http) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Invitation sent",
				team.invite(store, user(authentication), request.getEmail(), request.getRole(), ip(http),
						http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PatchMapping("/stores/{storeId}/team/{memberId}")
	public ResponseEntity<ApiResponse<MemberView>> role(@PathVariable String storeId, @PathVariable String memberId,
			@RequestBody RoleRequest request, Authentication authentication, HttpServletRequest http) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		return ResponseEntity.ok(ApiResponse.success("Role changed", team.changeRole(store, user(authentication),
				memberId, request.getRole(), ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@DeleteMapping("/stores/{storeId}/team/{memberId}")
	public ResponseEntity<Void> remove(@PathVariable String storeId, @PathVariable String memberId,
			Authentication authentication, HttpServletRequest http) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		team.remove(store, user(authentication), memberId, ip(http), http.getHeader(HttpHeaders.USER_AGENT));
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/stores/{storeId}/team/{memberId}/resend-invitation")
	public ResponseEntity<ApiResponse<MemberView>> resend(@PathVariable String storeId,
			@PathVariable String memberId, Authentication authentication, HttpServletRequest http) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		return ResponseEntity.ok(ApiResponse.success("Invitation sent", team.resend(store, user(authentication),
				memberId, ip(http), http.getHeader(HttpHeaders.USER_AGENT))));
	}

	// ------------------------------------------------------------------ security (R-20 / R-21)

	@GetMapping("/stores/{storeId}/security")
	public ResponseEntity<ApiResponse<SecurityView>> security(@PathVariable String storeId,
			@CookieValue(name = "refresh_token", required = false) String refreshToken,
			Authentication authentication) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		return ResponseEntity.ok(ApiResponse.success("OK", new SecurityView(store.getSettings().isTwoFactorRequired(),
				ownerHasTwoFactor(user(authentication)), sessions.list(user(authentication), refreshToken))));
	}

	@PatchMapping("/stores/{storeId}/security/two-factor-required")
	public ResponseEntity<ApiResponse<SecurityView>> requireTwoFactor(@PathVariable String storeId,
			@RequestBody RequiredRequest request,
			@CookieValue(name = "refresh_token", required = false) String refreshToken,
			Authentication authentication) {
		StoreDocument store = access.require(storeId, user(authentication), StoreRole.OWNER).store();
		if (request.getRequired() == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "required: is required");
		}
		if (request.getRequired() && !ownerHasTwoFactor(user(authentication))) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.UNPROCESSABLE,
					"Turn on two-factor authentication for your own account first");
		}
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new org.bson.types.ObjectId(storeId))),
				new Update().set("settings.twoFactorRequired", request.getRequired()).currentDate("updatedAt"),
				StoreDocument.class);
		return ResponseEntity.ok(ApiResponse.success("Saved", new SecurityView(request.getRequired(),
				ownerHasTwoFactor(user(authentication)), sessions.list(user(authentication), refreshToken))));
	}

	private boolean ownerHasTwoFactor(String userId) {
		return users.findById(userId).map(UserDocument::isTwoFactorEnabled).orElse(false);
	}

	// ------------------------------------------------------------------ the invited person

	@GetMapping("/account/invitations")
	public ResponseEntity<ApiResponse<List<InvitationForUser>>> mine(Authentication authentication) {
		return ResponseEntity.ok(ApiResponse.success("OK", team.pendingFor(me(authentication).getEmail())));
	}

	@PostMapping("/account/invitations/{token}/accept")
	public ResponseEntity<ApiResponse<InvitationForUser>> accept(@PathVariable String token,
			Authentication authentication, HttpServletRequest http) {
		return ResponseEntity.ok(ApiResponse.success("Joined", team.accept(me(authentication), token, ip(http),
				http.getHeader(HttpHeaders.USER_AGENT))));
	}

	@PostMapping("/account/invitations/{token}/decline")
	public ResponseEntity<Void> decline(@PathVariable String token, Authentication authentication) {
		team.decline(me(authentication), token);
		return ResponseEntity.noContent().build();
	}

	private UserDocument me(Authentication authentication) {
		return users.findById(user(authentication)).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
				ErrorCode.UNAUTHENTICATED, "Authentication required"));
	}

	private static String user(Authentication authentication) {
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
