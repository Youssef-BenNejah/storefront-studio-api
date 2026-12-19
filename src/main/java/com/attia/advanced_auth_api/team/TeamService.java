package com.attia.advanced_auth_api.team;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.RefreshTokenDocument;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.notification.NotificationService;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreMemberDocument;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.TokenHasher;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.bson.types.ObjectId;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** R-10 … R-14 and B-04 … B-06: who works on a store, and the invitation flow that adds people. */
@Service
public class TeamService {
	public static final Duration INVITATION_TTL = Duration.ofDays(7);
	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

	private final MongoTemplate mongo;
	private final MailService mail;
	private final AuditService audit;
	private final NotificationService notifications;
	private final AppProperties app;

	public TeamService(MongoTemplate mongo, MailService mail, AuditService audit, NotificationService notifications,
			AppProperties app) {
		this.mongo = mongo;
		this.mail = mail;
		this.audit = audit;
		this.notifications = notifications;
		this.app = app;
	}

	public record MemberView(String id, String name, String email, String role, String status, Instant lastActiveAt,
			Instant expiresAt) {
	}

	public record InvitationForUser(String id, String storeId, String storeName, String role, Instant expiresAt) {
	}

	// ------------------------------------------------------------------ R-10

	public List<MemberView> list(String storeId) {
		List<MemberView> out = new ArrayList<>();
		List<StoreMemberDocument> members = mongo.find(Query.query(Criteria.where("storeId").is(storeId)
				.and("status").is(StoreMemberDocument.ACTIVE)).with(Sort.by("createdAt")), StoreMemberDocument.class);
		for (StoreMemberDocument m : members) {
			UserDocument u = mongo.findById(m.getUserId(), UserDocument.class);
			RefreshTokenDocument last = mongo.findOne(Query.query(Criteria.where("userId").is(m.getUserId()))
					.with(Sort.by(Sort.Direction.DESC, "lastUsedAt")).limit(1), RefreshTokenDocument.class);
			out.add(new MemberView(m.getId(), u == null ? null : u.getFullName(), u == null ? null : u.getEmail(),
					m.getRole().name(), "active", last == null ? null : last.getLastUsedAt(), null));
		}
		for (StoreInvitationDocument i : mongo.find(Query.query(Criteria.where("storeId").is(storeId))
				.with(Sort.by("createdAt")), StoreInvitationDocument.class)) {
			out.add(new MemberView(i.getId(), null, i.getEmail(), i.getRole().name(),
					i.getExpiresAt().isBefore(Instant.now()) ? "expired" : "invited", null, i.getExpiresAt()));
		}
		return out;
	}

	// ------------------------------------------------------------------ R-11 / R-14

	public MemberView invite(StoreDocument store, String actorId, String emailIn, String roleIn, String ip,
			String agent) {
		String email = emailIn == null ? "" : emailIn.trim().toLowerCase(Locale.ROOT);
		List<FieldIssue> errors = new ArrayList<>();
		if (!EMAIL.matcher(email).matches() || email.length() > 254) {
			errors.add(new FieldIssue("email", "must be a valid e-mail address"));
		}
		StoreRole role = null;
		try {
			role = StoreRole.valueOf(roleIn == null ? "" : roleIn.trim().toUpperCase(Locale.ROOT));
			if (role == StoreRole.OWNER) {
				errors.add(new FieldIssue("role", "must be MANAGER or SUPPORT"));
			}
		} catch (IllegalArgumentException ex) {
			errors.add(new FieldIssue("role", "must be MANAGER or SUPPORT"));
		}
		if (!errors.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					errors.get(0).field() + ": " + errors.get(0).message(), errors);
		}
		UserDocument existing = mongo.findOne(Query.query(Criteria.where("email").is(email)), UserDocument.class);
		if (existing != null && mongo.exists(Query.query(Criteria.where("storeId").is(store.getId())
				.and("userId").is(existing.getId()).and("status").is(StoreMemberDocument.ACTIVE)),
				StoreMemberDocument.class)) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "That person is already on the team");
		}
		String token = TokenHasher.newOpaqueToken();
		StoreInvitationDocument pending = mongo.findOne(Query.query(Criteria.where("storeId").is(store.getId())
				.and("email").is(email)), StoreInvitationDocument.class);
		StoreInvitationDocument invitation;
		if (pending != null) {
			pending.setRole(role);
			invitation = refresh(pending, token);
		} else {
			invitation = mongo.insert(StoreInvitationDocument.builder().storeId(store.getId()).email(email)
					.role(role).tokenHash(TokenHasher.sha256(token)).invitedBy(actorId)
					.expiresAt(Instant.now().plus(INVITATION_TTL)).build());
		}
		send(store, invitation, token);
		audit.logStore(actorId, store.getId(), invitation.getId(), AuditAction.MEMBER_INVITED, ip, agent);
		return new MemberView(invitation.getId(), null, email, role.name(), "invited", null,
				invitation.getExpiresAt());
	}

	public MemberView resend(StoreDocument store, String actorId, String invitationId, String ip, String agent) {
		StoreInvitationDocument invitation = invitation(store.getId(), invitationId).orElseThrow(
				() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Invitation not found"));
		String token = TokenHasher.newOpaqueToken();
		StoreInvitationDocument refreshed = refresh(invitation, token);
		send(store, refreshed, token);
		audit.logStore(actorId, store.getId(), refreshed.getId(), AuditAction.MEMBER_INVITED, ip, agent);
		return new MemberView(refreshed.getId(), null, refreshed.getEmail(), refreshed.getRole().name(), "invited",
				null, refreshed.getExpiresAt());
	}

	private StoreInvitationDocument refresh(StoreInvitationDocument invitation, String token) {
		invitation.setTokenHash(TokenHasher.sha256(token));
		invitation.setExpiresAt(Instant.now().plus(INVITATION_TTL));
		return mongo.save(invitation);
	}

	private void send(StoreDocument store, StoreInvitationDocument invitation, String token) {
		String link = app.getFrontendBaseUrl().replaceAll("/+$", "") + "/accept-invitation?token=" + token;
		mail.sendTeamInvitation(invitation.getEmail(), store.getIdentity().getName(), invitation.getRole().name(),
				link);
	}

	// ------------------------------------------------------------------ R-12 / R-13

	public MemberView changeRole(StoreDocument store, String actorId, String memberId, String roleIn, String ip,
			String agent) {
		StoreRole role;
		try {
			role = StoreRole.valueOf(roleIn == null ? "" : roleIn.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"role: must be OWNER, MANAGER or SUPPORT",
					List.of(new FieldIssue("role", "must be OWNER, MANAGER or SUPPORT")));
		}
		Optional<StoreInvitationDocument> invitation = invitation(store.getId(), memberId);
		if (invitation.isPresent()) {
			if (role == StoreRole.OWNER) {
				throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
						"role: invitations are for MANAGER or SUPPORT");
			}
			StoreInvitationDocument i = invitation.get();
			i.setRole(role);
			mongo.save(i);
			return new MemberView(i.getId(), null, i.getEmail(), role.name(), "invited", null, i.getExpiresAt());
		}
		StoreMemberDocument member = member(store.getId(), memberId);
		if (member.getRole() == StoreRole.OWNER && role != StoreRole.OWNER) {
			requireAnotherOwner(store.getId(), member.getId());
		}
		StoreRole before = member.getRole();
		mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(member.getId()))),
				new Update().set("role", role).set("updatedAt", Instant.now()), StoreMemberDocument.class);
		if (before == StoreRole.OWNER && role != StoreRole.OWNER && ownerCount(store.getId()) == 0) {
			// two owners demoted each other at the same moment: put this one back
			mongo.updateFirst(Query.query(Criteria.where("_id").is(new ObjectId(member.getId()))),
					new Update().set("role", StoreRole.OWNER), StoreMemberDocument.class);
			throw lastOwner();
		}
		audit.logStore(actorId, store.getId(), member.getId(), AuditAction.MEMBER_ROLE_CHANGED, ip, agent);
		UserDocument u = mongo.findById(member.getUserId(), UserDocument.class);
		return new MemberView(member.getId(), u == null ? null : u.getFullName(), u == null ? null : u.getEmail(),
				role.name(), "active", null, null);
	}

	public void remove(StoreDocument store, String actorId, String memberId, String ip, String agent) {
		Optional<StoreInvitationDocument> invitation = invitation(store.getId(), memberId);
		if (invitation.isPresent()) {
			mongo.remove(invitation.get());
			audit.logStore(actorId, store.getId(), memberId, AuditAction.MEMBER_REMOVED, ip, agent);
			return;
		}
		StoreMemberDocument member = member(store.getId(), memberId);
		if (member.getRole() == StoreRole.OWNER) {
			requireAnotherOwner(store.getId(), member.getId());
		}
		mongo.remove(member);
		audit.logStore(actorId, store.getId(), member.getId(), AuditAction.MEMBER_REMOVED, ip, agent);
	}

	private void requireAnotherOwner(String storeId, String exceptMemberId) {
		long others = mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("status")
				.is(StoreMemberDocument.ACTIVE).and("role").is(StoreRole.OWNER.name())
				.and("_id").ne(new ObjectId(exceptMemberId))), StoreMemberDocument.class);
		if (others == 0) {
			throw lastOwner();
		}
	}

	private long ownerCount(String storeId) {
		return mongo.count(Query.query(Criteria.where("storeId").is(storeId).and("status")
				.is(StoreMemberDocument.ACTIVE).and("role").is(StoreRole.OWNER.name())), StoreMemberDocument.class);
	}

	private static ApiException lastOwner() {
		return new ApiException(HttpStatus.CONFLICT, ErrorCode.LAST_OWNER,
				"A store always needs one owner: make someone else an owner first");
	}

	private StoreMemberDocument member(String storeId, String memberId) {
		if (!ObjectId.isValid(memberId)) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Member not found");
		}
		StoreMemberDocument m = mongo.findOne(Query.query(Criteria.where("_id").is(new ObjectId(memberId))
				.and("storeId").is(storeId).and("status").is(StoreMemberDocument.ACTIVE)),
				StoreMemberDocument.class);
		if (m == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Member not found");
		}
		return m;
	}

	private Optional<StoreInvitationDocument> invitation(String storeId, String id) {
		if (!ObjectId.isValid(id)) {
			return Optional.empty();
		}
		return Optional.ofNullable(mongo.findOne(Query.query(Criteria.where("_id").is(new ObjectId(id))
				.and("storeId").is(storeId)), StoreInvitationDocument.class));
	}

	// ------------------------------------------------------------------ B-04 … B-06 (the invited person)

	public List<InvitationForUser> pendingFor(String email) {
		return mongo.find(Query.query(Criteria.where("email").is(email.toLowerCase(Locale.ROOT))
				.and("expiresAt").gt(Instant.now())), StoreInvitationDocument.class).stream().map(i -> {
					StoreDocument s = mongo.findById(i.getStoreId(), StoreDocument.class);
					return s == null || StoreDocument.DELETED.equals(s.getStatus()) ? null
							: new InvitationForUser(i.getId(), s.getId(), s.getIdentity().getName(),
									i.getRole().name(), i.getExpiresAt());
				}).filter(java.util.Objects::nonNull).toList();
	}

	/** Joins the store. {@code tokenOrId} is the mailed token, or the id B-04 listed for the signed-in person. */
	public InvitationForUser accept(UserDocument user, String tokenOrId, String ip, String agent) {
		StoreInvitationDocument invitation = forUser(user, tokenOrId);
		if (invitation.getExpiresAt().isBefore(Instant.now())) {
			throw new ApiException(HttpStatus.GONE, ErrorCode.TOKEN_EXPIRED, "This invitation has expired");
		}
		StoreDocument store = mongo.findById(invitation.getStoreId(), StoreDocument.class);
		if (store == null || StoreDocument.DELETED.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Invitation not found");
		}
		// the delete is the claim: only one request can consume the invitation
		if (mongo.remove(invitation).getDeletedCount() != 1) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Invitation not found");
		}
		try {
			mongo.insert(StoreMemberDocument.builder().storeId(store.getId()).userId(user.getId())
					.role(invitation.getRole()).status(StoreMemberDocument.ACTIVE)
					.invitedBy(invitation.getInvitedBy()).build());
		} catch (DuplicateKeyException ex) {
			// already a member (for example an owner invited under a second address): keep the existing role
		}
		notifications.create(store.getId(), "team.joined", "New team member",
				(user.getFullName() == null ? user.getEmail() : user.getFullName()) + " joined as "
						+ invitation.getRole().name().toLowerCase(Locale.ROOT), "/settings");
		audit.logStore(user.getId(), store.getId(), invitation.getId(), AuditAction.MEMBER_JOINED, ip, agent);
		return new InvitationForUser(invitation.getId(), store.getId(), store.getIdentity().getName(),
				invitation.getRole().name(), invitation.getExpiresAt());
	}

	public void decline(UserDocument user, String tokenOrId) {
		mongo.remove(forUser(user, tokenOrId));
	}

	private StoreInvitationDocument forUser(UserDocument user, String tokenOrId) {
		Query byToken = Query.query(Criteria.where("tokenHash").is(TokenHasher.sha256(tokenOrId)));
		StoreInvitationDocument found = mongo.findOne(byToken, StoreInvitationDocument.class);
		if (found == null && ObjectId.isValid(tokenOrId)) {
			found = mongo.findById(tokenOrId, StoreInvitationDocument.class);
		}
		// somebody else's invitation looks the same as a missing one
		if (found == null || !found.getEmail().equalsIgnoreCase(user.getEmail())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Invitation not found");
		}
		return found;
	}
}
