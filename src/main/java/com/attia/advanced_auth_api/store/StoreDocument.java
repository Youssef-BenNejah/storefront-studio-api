package com.attia.advanced_auth_api.store;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

/** BACKEND-API.md 4.2 {@code stores}. The design lives in {@code store_designs}. */
@Document(collection = "stores")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoreDocument {
	public static final String LIVE = "live";
	public static final String PROVISIONING = "provisioning";
	public static final String SUSPENDED = "suspended";
	public static final String DELETED = "deleted";

	@Id
	private String id;
	private String ownerId;
	private String slug;
	private String status;
	private Identity identity;
	private Domain domain;
	/** Lower-case domain, set only while the store is not deleted, so a deleted store frees its domain. */
	private String domainKey;
	private Settings settings;
	@Builder.Default
	private Counters counters = new Counters();
	private Provisioning provisioning;
	private Integer publishedDesignVersion;
	private Integer uniquenessScore;
	private Instant credentialsRevealedAt;
	/** The store admin login created by provisioning; the temporary password is AES-GCM encrypted until revealed. */
	private Credentials credentials;
	private Instant deletedAt;
	private Instant purgeAt;
	/** V-05: set while the platform has the store suspended. */
	private Instant suspendedAt;
	private String suspendReason;
	private String createdBy;
	@Version
	private Long version;
	@CreatedDate
	private Instant createdAt;
	@LastModifiedDate
	private Instant updatedAt;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Identity {
		private String name;
		private String slogan;
		private String description;
		private String logoAssetId;
		private String logoDataUrl;
		private String logoMode;
		private String businessType;
		/** The owner's own name for what they sell; businessType is then the closest built-in type. */
		private String businessTypeLabel;
		private String language;
		private String currency;
		private String country;
		private String email;
		private String phone;
		private Map<String, String> socials = new HashMap<>();
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Domain {
		private String name;
		private String mode;
		private String registrar;
		private String dnsStatus;
		private String sslStatus;
		private Instant verifiedAt;
		private Instant sslIssuedAt;
		private String dnsToken;
		/** H-10: redirect flags; null counts as the default (both on). */
		private Boolean wwwToApex;
		private Boolean httpToHttps;
		/** H-03: the simulated purchase record. */
		private String purchaseRef;
		private Instant purchasedAt;
		/** True only after a real DNS check and a real certificate; the simulation never sets it. */
		private Boolean live;
		/** Outcome of the last check in words, and when it ran. */
		private String detail;
		private Instant checkedAt;

		public boolean isServedLive() {
			return Boolean.TRUE.equals(live);
		}

		public Domain(String name, String mode, String registrar, String dnsStatus, String sslStatus,
				Instant verifiedAt, Instant sslIssuedAt, String dnsToken) {
			this.name = name;
			this.mode = mode;
			this.registrar = registrar;
			this.dnsStatus = dnsStatus;
			this.sslStatus = sslStatus;
			this.verifiedAt = verifiedAt;
			this.sslIssuedAt = sslIssuedAt;
			this.dnsToken = dnsToken;
		}
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Settings {
		private double taxRate;
		private double shippingFlatRate;
		private double freeShippingOver;
		private boolean pickupEnabled;
		private List<String> paymentMethods = new ArrayList<>();
		private List<String> pages = new ArrayList<>();
		private String footerText;
		private Map<String, String> socials = new HashMap<>();
		private String notificationEmail;
		private String checkoutStyle;
		private Map<String, String> legal = new HashMap<>();
		private boolean twoFactorRequired;
		/** Custom titles of the static pages (R-05); the defaults apply when absent. */
		private Map<String, String> pageTitles = new HashMap<>();
		/** T-04: storefront wording overrides per language ({@code lang -> key -> text}). */
		private Map<String, Map<String, String>> strings = new HashMap<>();
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Counters {
		private long orderSeq;
		private long productSeq;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Credentials {
		private String email;
		/** Present only until I-02 reveals it; cleared atomically by the reveal. */
		private String passwordCipher;
		private Instant revealedAt;
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Provisioning {
		private String jobId;
		private Instant completedAt;
	}
}
