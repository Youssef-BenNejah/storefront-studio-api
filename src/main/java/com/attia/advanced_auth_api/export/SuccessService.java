package com.attia.advanced_auth_api.export;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.config.RateLimitRule;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.domain.DomainService;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.export.ExportDtos.CredentialsInfo;
import com.attia.advanced_auth_api.export.ExportDtos.Qr;
import com.attia.advanced_auth_api.export.ExportDtos.Revealed;
import com.attia.advanced_auth_api.export.ExportDtos.Sent;
import com.attia.advanced_auth_api.export.ExportDtos.ShareLink;
import com.attia.advanced_auth_api.export.ExportDtos.SuccessView;
import com.attia.advanced_auth_api.media.MediaProperties;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.service.MailService;
import com.attia.advanced_auth_api.service.RateLimitService;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.store.StoreUpdater;
import com.attia.advanced_auth_api.util.AppSecrets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** I-01 … I-04, I-10, I-11: the success screen, the one-time credentials reveal, the access mail and the QR code. */
@Service
public class SuccessService {
	private static final RateLimitRule EMAIL_LIMIT = new RateLimitRule("credentials-email",
			"/api/v1/stores/credentials/email", 3, Duration.ofHours(1), false);

	private final StoreAccessService access;
	private final StoreRepository stores;
	private final StoreUpdater updater;
	private final DomainService domains;
	private final QrService qr;
	private final AppSecrets secrets;
	private final UserRepository users;
	private final MailService mail;
	private final RateLimitService rateLimit;
	private final AuditService audit;
	private final AppProperties app;
	private final MediaProperties media;
	private final MongoTemplate mongo;

	public SuccessService(StoreAccessService access, StoreRepository stores, StoreUpdater updater,
			DomainService domains, QrService qr, AppSecrets secrets, UserRepository users, MailService mail,
			RateLimitService rateLimit, AuditService audit, AppProperties app, MediaProperties media,
			MongoTemplate mongo) {
		this.access = access;
		this.stores = stores;
		this.updater = updater;
		this.domains = domains;
		this.qr = qr;
		this.secrets = secrets;
		this.users = users;
		this.mail = mail;
		this.rateLimit = rateLimit;
		this.audit = audit;
		this.app = app;
		this.media = media;
		this.mongo = mongo;
	}

	static String storeUrl(StoreDocument store) {
		return "https://" + store.getDomain().getName();
	}

	private String pngUrl(StoreDocument store) {
		return media.getBaseUrl() + "/api/v1/stores/" + store.getId() + "/qr?format=png&size=512";
	}

	// ------------------------------------------------------------------ I-01

	public SuccessView success(String storeId, String userId) {
		StoreDocument store = domains.withToken(access.require(storeId, userId, StoreRole.OWNER).store());
		String url = storeUrl(store);
		StoreDocument.Credentials c = store.getCredentials();
		boolean available = c != null && c.getPasswordCipher() != null && c.getRevealedAt() == null;
		String email = c != null && c.getEmail() != null ? c.getEmail() : ownerEmail(store);
		return new SuccessView(url, url + "/admin", store.getStatus(), new Qr(qr.svg(url), pngUrl(store)),
				domains.view(store), nextSteps(store),
				new CredentialsInfo(available, email, store.getCredentialsRevealedAt() != null));
	}

	private static List<String> nextSteps(StoreDocument store) {
		String domain = store.getDomain().getName();
		boolean verified = "verified".equals(store.getDomain().getDnsStatus());
		return List.of(
				verified ? "Your domain " + domain + " is connected." : "Add the DNS records at your registrar so "
						+ domain + " points to your store.",
				"Add your products and prices in the admin dashboard.",
				"Place a test order on your storefront and check the confirmation e-mail.",
				"Share your store: print the QR code or send the link.");
	}

	private String ownerEmail(StoreDocument store) {
		return users.findById(store.getOwnerId()).map(UserDocument::getEmail).orElse(null);
	}

	// ------------------------------------------------------------------ I-02 / I-03

	/** One time only: the first call to win the atomic update gets the password, every later call gets 410. */
	public Revealed reveal(String storeId, String userId, String ip, String userAgent) {
		access.require(storeId, userId, StoreRole.OWNER);
		StoreDocument before = mongo.findAndModify(
				Query.query(Criteria.where("_id").is(storeId).and("credentials.passwordCipher").ne(null)
						.and("credentials.revealedAt").is(null)),
				new Update().unset("credentials.passwordCipher").set("credentials.revealedAt", Instant.now())
						.inc("version", 1),
				FindAndModifyOptions.options().returnNew(false), StoreDocument.class);
		if (before == null) {
			StoreDocument current = stores.findById(storeId).orElseThrow();
			if (current.getCredentials() != null && current.getCredentials().getRevealedAt() != null) {
				throw new ApiException(HttpStatus.GONE, ErrorCode.ALREADY_REVEALED,
						"The temporary password was already shown and is no longer stored");
			}
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND,
					"This store has no temporary password: sign in with your platform account");
		}
		String plain = secrets.decrypt("store-credentials", before.getCredentials().getPasswordCipher());
		audit.logStore(userId, storeId, storeId, AuditAction.CREDENTIALS_REVEALED, ip, userAgent);
		return new Revealed(before.getCredentials().getEmail(), plain);
	}

	/** "I saved it": marks the screen as done and makes sure no password is left behind. */
	public void acknowledge(String storeId, String userId) {
		access.require(storeId, userId, StoreRole.OWNER);
		Update update = new Update().set("credentialsRevealedAt", Instant.now());
		StoreDocument store = stores.findById(storeId).orElseThrow();
		if (store.getCredentials() != null && store.getCredentials().getPasswordCipher() != null) {
			update.unset("credentials.passwordCipher").set("credentials.revealedAt", Instant.now());
		}
		updater.apply(storeId, update);
	}

	// ------------------------------------------------------------------ I-04

	public Sent sendAccessMail(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		String subject = userId + ":" + storeId;
		OptionalLong wait = rateLimit.tryConsume(EMAIL_LIMIT, subject);
		if (wait.isPresent()) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCode.RATE_LIMITED,
					"Too many e-mails, try again later", wait.getAsLong());
		}
		Set<String> to = new LinkedHashSet<>();
		String owner = ownerEmail(store);
		if (owner != null) {
			to.add(owner);
		}
		if (store.getCredentials() != null && store.getCredentials().getEmail() != null) {
			to.add(store.getCredentials().getEmail());
		}
		String url = storeUrl(store);
		for (String address : to) {
			mail.sendStoreAccess(address, store.getIdentity().getName(), url, url + "/admin");
		}
		return new Sent(List.copyOf(to));
	}

	// ------------------------------------------------------------------ I-10 / I-11

	private StoreDocument liveStore(String storeId) {
		StoreDocument store = org.bson.types.ObjectId.isValid(storeId) ? stores.findById(storeId).orElse(null) : null;
		if (store == null || !StoreDocument.LIVE.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Store not found");
		}
		return store;
	}

	public byte[] qrPng(String storeId, int size) {
		return qr.png(storeUrl(liveStore(storeId)), Math.max(64, Math.min(1024, size)));
	}

	public String qrSvg(String storeId) {
		return qr.svg(storeUrl(liveStore(storeId)));
	}

	public ShareLink shareLink(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.MANAGER).store();
		return new ShareLink(storeUrl(store), app.getFrontendBaseUrl() + "/site/" + store.getId(),
				store.getIdentity().getName(), store.getIdentity().getSlogan(), pngUrl(store));
	}
}
