package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.design.DesignConfig;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.Data;

/** Request and response shapes of the store endpoints (BACKEND-API.md F-01 … F-10). */
public final class StoreDtos {
	private StoreDtos() {
	}

	@Data
	public static class IdentityInput {
		private String name;
		private String slogan;
		private String description;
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
		private Map<String, String> socials;
	}

	@Data
	public static class DomainInput {
		private String name;
		private String mode;
		private String registrar;
	}

	@Data
	public static class DiscountInput {
		private String code;
		private String type;
		private Double value;
		private Double minimum;
		private Long expiresAt;
		private Integer usageLimit;
		private Boolean active;
	}

	@Data
	public static class SettingsInput {
		private Double taxRate;
		private Double shippingFlatRate;
		private Double freeShippingOver;
		private Boolean pickupEnabled;
		private List<String> paymentMethods;
		private List<String> pages;
		private String footerText;
		private Map<String, String> socials;
		private String notificationEmail;
		private String checkoutStyle;
		private Map<String, String> legal;
		private Boolean twoFactorRequired;
		private List<DiscountInput> discounts;
	}

	@Data
	public static class CatalogSeedInput {
		private String type;
		private String language;
		private Long seed;
	}

	/** The store admin login chosen in the wizard. The plain password is only read to hash it. */
	@Data
	public static class AdminInput {
		private String email;
		private String fullName;
		/** {@code generate}: the platform makes a temporary password (revealed once, I-02); {@code own}: yours. */
		private String passwordMode;
		private String password;
	}

	@Data
	public static class CreateStoreRequest {
		private IdentityInput identity;
		private DomainInput domain;
		private DesignConfig design;
		private SettingsInput settings;
		private Integer productCount;
		private CatalogSeedInput catalogSeed;
		private AdminInput admin;
	}

	/** PATCH /stores/{id}: every field is optional, only the sent ones change. */
	@Data
	public static class PatchIdentityRequest {
		private String name;
		private String slogan;
		private String description;
		private String logoDataUrl;
		private String logoMode;
		private String email;
		private String phone;
		private Map<String, String> socials;
	}

	@Data
	public static class PatchLocaleRequest {
		private String language;
		private String currency;
		private String country;
	}

	@Data
	public static class DeleteStoreRequest {
		private String confirmName;
		private String password;
	}

	public record DomainView(String name, String mode, String registrar, String dnsStatus, String sslStatus,
			Instant verifiedAt, Instant sslIssuedAt) {
	}

	public record Counts(long products, long orders) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record StoreView(String id, String slug, String status, StoreDocument.Identity identity,
			DomainView domain, DesignConfig design, Integer publishedDesignVersion,
			StoreDocument.Settings settings, Counts counts, Integer uniquenessScore, String thumbnail, String role,
			Instant createdAt, Instant updatedAt, Long version) {
	}

	public record CreatedStore(String id, String slug, String status) {
	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	public record CreateStoreResult(CreatedStore store, String jobId) {
	}

	public record SlugAvailability(boolean available, List<String> suggestions) {
	}

	public record StoreSummary(String storeId, Counts counts, double revenue30d, Instant lastOrderAt,
			String health) {
	}

	public record OtherDesign(String storeId, String name, DesignConfig design) {
	}
}
