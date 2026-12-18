package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.design.DesignPresets;
import com.attia.advanced_auth_api.design.LogoGenerator;
import com.attia.advanced_auth_api.design.SurpriseEngine;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import com.attia.advanced_auth_api.repository.UserRepository;
import com.attia.advanced_auth_api.store.StoreDtos.CatalogSeedInput;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.DomainInput;
import com.attia.advanced_auth_api.store.StoreDtos.IdentityInput;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Seeds the demo account and its 8 sample stores (BACKEND-API.md 7.7). Runs only when {@code DEMO_MODE=true}
 * and never in production. The credentials are public demo values.
 */
@Component
@ConditionalOnProperty(prefix = "app", name = "demo-mode", havingValue = "true")
public class DemoSeedRunner implements ApplicationRunner {
	public static final String DEMO_EMAIL = "admin@demo.store";
	public static final String DEMO_PASSWORD = "Demo-Admin-2026";
	private static final Logger LOG = LoggerFactory.getLogger(DemoSeedRunner.class);

	private record Demo(String type, long seed, String name, String domain) {
	}

	private static final List<Demo> DEMOS = List.of(
			new Demo("perfume-beauty", 4121, "Maison Néroli", "maisonneroli.com"),
			new Demo("fashion", 5290, "Atelier Noma", "ateliernoma.com"),
			new Demo("electronics", 7314, "Volt Lab", "voltlab.store"),
			new Demo("food-grocery", 3188, "Olive & Grain", "oliveandgrain.com"),
			new Demo("home-decor", 6402, "Casa Lumen", "casalumen.com"),
			new Demo("books-stationery", 8821, "Paper Fox", "paperfox.shop"),
			new Demo("kids-toys", 2276, "Bonbon & Pip", "bonbonandpip.com"),
			new Demo("sports", 9153, "Ridge Outdoor", "ridgeoutdoor.com"));

	private final AppProperties appProperties;
	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final StoreRepository stores;
	private final StoreService storeService;
	private final DesignPresets presets;
	private final SurpriseEngine surprise;

	public DemoSeedRunner(AppProperties appProperties, UserRepository users, PasswordEncoder passwordEncoder,
			StoreRepository stores, StoreService storeService, DesignPresets presets, SurpriseEngine surprise) {
		this.appProperties = appProperties;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.stores = stores;
		this.storeService = storeService;
		this.presets = presets;
		this.surprise = surprise;
	}

	@Override
	public void run(ApplicationArguments args) {
		if ("prod".equalsIgnoreCase(appProperties.getEnv()) || "production".equalsIgnoreCase(appProperties.getEnv())) {
			LOG.warn("DEMO_MODE is ignored in production");
			return;
		}
		seed();
	}

	/** Idempotent: creates the demo user and any demo store that does not exist yet. */
	public void seed() {
		UserDocument user = users.findByEmail(DEMO_EMAIL).orElseGet(() -> users.save(UserDocument.builder()
				.email(DEMO_EMAIL).fullName("Alex Demo").passwordHash(passwordEncoder.encode(DEMO_PASSWORD))
				.role(Role.USER).emailVerified(true).build()));
		int created = 0;
		for (Demo demo : DEMOS) {
			if (stores.existsByDomainKey(demo.domain())) {
				continue;
			}
			StoreDocument store = storeService.createStore(user.getId(), requestFor(demo), "127.0.0.1",
					"demo-seed", false);
			store.getDomain().setDnsStatus("verified");
			store.getDomain().setSslStatus("issued");
			store.getDomain().setVerifiedAt(Instant.now());
			store.getDomain().setSslIssuedAt(Instant.now());
			stores.save(store);
			created++;
		}
		LOG.info("Demo seed finished: {} store(s) created for {}", created, DEMO_EMAIL);
	}

	/** Mirrors {@code createDefaultDraft} + {@code surprise(..., "all")} from the frontend (lib/seed/demo.ts). */
	private CreateStoreRequest requestFor(Demo demo) {
		DesignConfig base = presets.createDefaultDesign(demo.type(), "en", 48213);
		DesignConfig design = surprise.surprise(base, demo.seed(), "all", List.of(), false);
		IdentityInput identity = new IdentityInput();
		identity.setName(demo.name());
		String subtitle = base.getContent().getHeroSubtitle();
		String slogan = subtitle.contains(".") ? subtitle.substring(0, subtitle.indexOf('.')) : subtitle;
		identity.setSlogan(clampSlogan(slogan, 80));
		identity.setDescription("An independent " + demo.type().replaceFirst("-", " ") + " studio offering a "
				+ "tightly edited collection, personal service and delivery that feels considered from door to door.");
		identity.setLogoDataUrl(LogoGenerator.forName(demo.name(), design));
		identity.setLogoMode("generated-monogram");
		identity.setBusinessType(demo.type());
		identity.setLanguage("en");
		identity.setCurrency("food-grocery".equals(demo.type()) ? "EUR" : "USD");
		identity.setCountry("France");
		identity.setEmail("hello@" + demo.domain());
		identity.setPhone("+33 1 84 80 20 20");
		Map<String, String> socials = new HashMap<>();
		String handle = demo.domain().substring(0, demo.domain().indexOf('.'));
		socials.put("instagram", "@" + handle);
		socials.put("facebook", handle);
		socials.put("tiktok", "@" + handle);
		identity.setSocials(socials);
		DomainInput domain = new DomainInput();
		domain.setName(demo.domain());
		domain.setMode("bought-elsewhere");
		domain.setRegistrar("Cloudflare");
		StoreDtos.SettingsInput settings = new StoreDtos.SettingsInput();
		settings.setNotificationEmail("hello@" + demo.domain());
		CatalogSeedInput catalogSeed = new CatalogSeedInput();
		catalogSeed.setType(demo.type());
		catalogSeed.setLanguage("en");
		catalogSeed.setSeed(design.getSeed());
		CreateStoreRequest request = new CreateStoreRequest();
		request.setIdentity(identity);
		request.setDomain(domain);
		request.setDesign(design);
		request.setSettings(settings);
		request.setProductCount(16);
		request.setCatalogSeed(catalogSeed);
		return request;
	}

	/** Port of {@code clampSlogan}: cut at a word boundary when that keeps more than 40 characters. */
	static String clampSlogan(String text, int max) {
		if (text.length() <= max) {
			return text;
		}
		String cut = text.substring(0, max);
		int i = cut.lastIndexOf(' ');
		return (i > 40 ? cut.substring(0, i) : cut).replaceAll("[,;:\\s]+$", "");
	}
}
