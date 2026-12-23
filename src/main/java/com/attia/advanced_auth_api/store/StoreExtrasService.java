package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.catalog.CategoryDocument;
import com.attia.advanced_auth_api.catalog.CategoryRepository;
import com.attia.advanced_auth_api.catalog.ProductDocument;
import com.attia.advanced_auth_api.catalog.ProductRepository;
import com.attia.advanced_auth_api.design.DesignConfig;
import com.attia.advanced_auth_api.design.PaletteTokens;
import com.attia.advanced_auth_api.design.UniquenessEngine;
import com.attia.advanced_auth_api.document.AuditAction;
import com.attia.advanced_auth_api.draft.WizardDraftService;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.FieldIssue;
import com.attia.advanced_auth_api.service.AuditService;
import com.attia.advanced_auth_api.store.StoreAccessService.StoreAccess;
import com.attia.advanced_auth_api.store.StoreDtos.CreateStoreRequest;
import com.attia.advanced_auth_api.store.StoreDtos.IdentityInput;
import com.attia.advanced_auth_api.store.StoreDtos.OtherDesign;
import com.attia.advanced_auth_api.store.StoreDtos.StoreView;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** F-06, F-08, F-11, F-12 (BACKEND-API.md section 5.F). */
@Service
public class StoreExtrasService {
	private final StoreRepository stores;
	private final StoreMemberRepository members;
	private final StoreDesignRepository designs;
	private final CategoryRepository categories;
	private final ProductRepository products;
	private final StoreAccessService access;
	private final StoreService storeService;
	private final WizardDraftService drafts;
	private final UniquenessEngine uniqueness;
	private final AuditService audit;
	private final ObjectMapper mapper = new ObjectMapper();

	public StoreExtrasService(StoreRepository stores, StoreMemberRepository members, StoreDesignRepository designs,
			CategoryRepository categories, ProductRepository products, StoreAccessService access,
			StoreService storeService, WizardDraftService drafts, UniquenessEngine uniqueness,
			AuditService audit) {
		this.stores = stores;
		this.members = members;
		this.designs = designs;
		this.categories = categories;
		this.products = products;
		this.access = access;
		this.storeService = storeService;
		this.drafts = drafts;
		this.uniqueness = uniqueness;
		this.audit = audit;
	}

	// ------------------------------------------------------------------ F-06

	public record Duplicated(String mode, String storeId, String slug, boolean draftSaved, int productsCopied) {
	}

	private DesignConfig publishedDesign(StoreDocument store) {
		return designs.findByStoreIdAndVersion(store.getId(),
				store.getPublishedDesignVersion() == null ? -1 : store.getPublishedDesignVersion())
				.map(StoreDesignDocument::getConfig).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
						ErrorCode.CONFLICT, "The store has no published design"));
	}

	public Duplicated duplicate(String storeId, String userId, StoreExtrasController.DuplicateRequest request,
			String ip, String agent) {
		StoreDocument store = access.require(storeId, userId, StoreRole.OWNER).store();
		String mode = request == null || request.getMode() == null ? "design" : request.getMode();
		DesignConfig design = publishedDesign(store);
		if ("design".equals(mode)) {
			Map<String, Object> identity = new LinkedHashMap<>();
			StoreDocument.Identity i = store.getIdentity();
			identity.put("name", "");
			identity.put("slogan", i.getSlogan() == null ? "" : i.getSlogan());
			identity.put("description", i.getDescription() == null ? "" : i.getDescription());
			identity.put("businessType", i.getBusinessType());
			identity.put("businessTypeLabel", i.getBusinessTypeLabel());
			identity.put("language", i.getLanguage());
			identity.put("currency", i.getCurrency());
			identity.put("country", i.getCountry());
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("identity", identity);
			body.put("design", mapper.convertValue(design, new TypeReference<Map<String, Object>>() {
			}));
			body.put("step", 0);
			drafts.save(userId, body);
			audit.logStore(userId, storeId, storeId, AuditAction.STORE_DUPLICATED, ip, agent);
			return new Duplicated("design", null, null, true, 0);
		}
		if (!"store".equals(mode)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "mode: must be design or store",
					List.of(new FieldIssue("mode", "must be design or store")));
		}
		if (request.getDomain() == null || request.getDomain().getName() == null
				|| request.getDomain().getName().isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"domain.name: a new domain is required", List.of(new FieldIssue("domain.name", "is required")));
		}
		StoreDocument.Identity i = store.getIdentity();
		IdentityInput identity = new IdentityInput();
		identity.setName(request.getName() != null && !request.getName().isBlank() ? request.getName().trim()
				: i.getName() + " copy");
		identity.setSlogan(i.getSlogan());
		identity.setDescription(i.getDescription());
		identity.setLogoMode("generated-monogram");
		identity.setBusinessType(i.getBusinessType());
		identity.setBusinessTypeLabel(i.getBusinessTypeLabel());
		identity.setLanguage(i.getLanguage());
		identity.setCurrency(i.getCurrency());
		identity.setCountry(i.getCountry());
		identity.setEmail(i.getEmail());
		identity.setPhone(i.getPhone());
		identity.setSocials(i.getSocials());
		CreateStoreRequest create = new CreateStoreRequest();
		create.setIdentity(identity);
		create.setDomain(request.getDomain());
		create.setDesign(design);
		create.setProductCount(0);
		StoreDocument copy = storeService.createStore(userId, create, ip, agent, false);
		int copied = cloneCatalog(storeId, copy.getId());
		audit.logStore(userId, copy.getId(), storeId, AuditAction.STORE_DUPLICATED, ip, agent);
		return new Duplicated("store", copy.getId(), copy.getSlug(), false, copied);
	}

	private int cloneCatalog(String fromStoreId, String toStoreId) {
		Map<String, String> categoryMap = new HashMap<>();
		categories.findByStoreIdOrderByPositionAsc(toStoreId).forEach(categories::delete);
		for (CategoryDocument c : categories.findByStoreIdOrderByPositionAsc(fromStoreId)) {
			String oldId = c.getId();
			c.setId(null);
			c.setStoreId(toStoreId);
			c.setCreatedAt(null);
			c.setUpdatedAt(null);
			categoryMap.put(oldId, categories.save(c).getId());
		}
		int n = 0;
		for (ProductDocument p : products.findByStoreIdAndDeletedAtIsNull(fromStoreId)) {
			p.setId(null);
			p.setStoreId(toStoreId);
			p.setCategoryId(categoryMap.get(p.getCategoryId()));
			p.setCreatedAt(null);
			p.setUpdatedAt(null);
			products.save(p);
			n++;
		}
		return n;
	}

	// ------------------------------------------------------------------ F-08

	public record DeletedStore(String id, String name, String domain, Instant deletedAt, Instant purgeAt) {
	}

	/** The caller's own deleted stores that can still be restored (their 30-day window is open). */
	public List<DeletedStore> deleted(String userId) {
		List<String> owned = members.findByUserIdAndStatus(userId, StoreMemberDocument.ACTIVE).stream()
				.filter(m -> m.getRole() == StoreRole.OWNER).map(StoreMemberDocument::getStoreId).toList();
		Instant now = Instant.now();
		return stores.findAllById(owned).stream()
				.filter(x -> StoreDocument.DELETED.equals(x.getStatus())
						&& (x.getPurgeAt() == null || x.getPurgeAt().isAfter(now)))
				.map(x -> new DeletedStore(x.getId(), x.getIdentity().getName(), x.getDomain() == null ? null
						: x.getDomain().getName(), x.getDeletedAt(), x.getPurgeAt()))
				.sorted((a, b) -> b.deletedAt() == null || a.deletedAt() == null ? 0
						: b.deletedAt().compareTo(a.deletedAt()))
				.toList();
	}

	public StoreView restore(String storeId, String userId, String ip, String agent) {
		if (storeId == null || !org.bson.types.ObjectId.isValid(storeId)) {
			throw notFound();
		}
		StoreDocument store = stores.findById(storeId).orElseThrow(StoreExtrasService::notFound);
		StoreMemberDocument member = members.findByStoreIdAndUserIdAndStatus(storeId, userId,
				StoreMemberDocument.ACTIVE).orElseThrow(StoreExtrasService::notFound);
		if (!member.getRole().atLeast(StoreRole.OWNER)) {
			throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "This action needs the owner role");
		}
		if (!StoreDocument.DELETED.equals(store.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT, "This store is not deleted");
		}
		if (store.getPurgeAt() != null && store.getPurgeAt().isBefore(Instant.now())) {
			throw new ApiException(HttpStatus.GONE, ErrorCode.NOT_FOUND, "The 30-day restore window has passed");
		}
		String key = store.getDomain() == null || store.getDomain().getName() == null ? null
				: store.getDomain().getName().toLowerCase();
		if (key != null && stores.existsByDomainKey(key)) {
			throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
					"The domain " + key + " is now used by another store");
		}
		store.setStatus(StoreDocument.LIVE);
		store.setDeletedAt(null);
		store.setPurgeAt(null);
		store.setDomainKey(key);
		stores.save(store);
		audit.logStore(userId, storeId, storeId, AuditAction.STORE_RESTORED, ip, agent);
		return storeService.get(storeId, userId);
	}

	// ------------------------------------------------------------------ F-11

	public record Side(String storeId, String name, DesignConfig design) {
	}

	public record Compared(List<Side> stores, List<UniquenessEngine.Factor> factors, int difference,
			int similarity) {
	}

	public Compared compare(String userId, List<String> ids) {
		if (ids == null || ids.size() != 2 || ids.get(0) == null || ids.get(0).equals(ids.get(1))) {
			throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
					"storeIds: send exactly two different store ids",
					List.of(new FieldIssue("storeIds", "must hold two different ids")));
		}
		List<OtherDesign> found = storeService.designsOfUser(userId, ids);
		OtherDesign a = found.stream().filter(d -> d.storeId().equals(ids.get(0))).findFirst()
				.orElseThrow(StoreExtrasService::notFound);
		OtherDesign b = found.stream().filter(d -> d.storeId().equals(ids.get(1))).findFirst()
				.orElseThrow(StoreExtrasService::notFound);
		UniquenessEngine.Comparison c = uniqueness.compare(a.design(), b.design());
		return new Compared(List.of(new Side(a.storeId(), a.name(), a.design()),
				new Side(b.storeId(), b.name(), b.design())), c.breakdown(), c.score(), 100 - c.score());
	}

	// ------------------------------------------------------------------ F-12

	public record Thumb(byte[] png, String etag) {
	}

	public Thumb thumbnail(String storeId, String userId) {
		StoreDocument store = access.require(storeId, userId, StoreRole.SUPPORT).store();
		DesignConfig d = publishedDesign(store);
		PaletteTokens p = d.getPalette();
		int w = 640;
		int h = 400;
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(color(p.getBackground()));
			g.fillRect(0, 0, w, h);
			int radius = (int) Math.max(0, Math.min(24, d.getShape().getRadius()));
			// announcement bar + header
			g.setColor(color(p.getPrimary()));
			g.fillRect(0, 0, w, 22);
			g.setColor(color(p.getPrimaryContrast()));
			g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
			centered(g, d.getContent() == null ? "" : String.valueOf(d.getContent().getAnnouncement()), w / 2, 15);
			g.setColor(color(p.getSurface()));
			g.fillRect(0, 22, w, 44);
			g.setColor(color(p.getText()));
			g.setFont(new Font(Font.SERIF, Font.BOLD, 20));
			g.drawString(store.getIdentity().getName(), 24, 52);
			g.setColor(color(p.getTextMuted()));
			g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
			g.drawString("Shop    About    Contact", w - 230, 50);
			// hero
			g.setColor(color(p.getSurfaceAlt()));
			g.fillRoundRect(24, 84, w - 48, 150, radius, radius);
			g.setColor(color(p.getText()));
			g.setFont(new Font(Font.SERIF, Font.BOLD, 26));
			String title = d.getContent() == null || d.getContent().getHeroTitle() == null ? ""
					: d.getContent().getHeroTitle();
			g.drawString(clip(g, title, w - 120), 52, 150);
			g.setColor(color(p.getTextMuted()));
			g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
			String sub = d.getContent() == null || d.getContent().getHeroSubtitle() == null ? ""
					: d.getContent().getHeroSubtitle();
			g.drawString(clip(g, sub, w - 120), 52, 176);
			g.setColor(color(p.getPrimary()));
			g.fillRoundRect(52, 192, 110, 28, radius, radius);
			g.setColor(color(p.getPrimaryContrast()));
			g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
			String cta = d.getContent() == null || d.getContent().getHeroCta() == null ? "Shop"
					: d.getContent().getHeroCta();
			centered(g, clip(g, cta, 96), 107, 210);
			// product cards
			int cardW = (w - 48 - 3 * 14) / 4;
			Color[] accents = {color(p.getAccent()), color(p.getSecondary()), color(p.getPrimary()),
					color(p.getSurfaceAlt())};
			for (int n = 0; n < 4; n++) {
				int x = 24 + n * (cardW + 14);
				g.setColor(color(p.getSurface()));
				g.fillRoundRect(x, 252, cardW, 128, radius, radius);
				g.setColor(color(p.getBorder()));
				g.drawRoundRect(x, 252, cardW, 128, radius, radius);
				g.setColor(accents[n]);
				g.fillRoundRect(x + 8, 260, cardW - 16, 72, Math.max(0, radius - 4), Math.max(0, radius - 4));
				g.setColor(color(p.getText()));
				g.fillRect(x + 8, 344, cardW / 2, 5);
				g.setColor(color(p.getTextMuted()));
				g.fillRect(x + 8, 358, cardW / 3, 5);
			}
		} finally {
			g.dispose();
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			ImageIO.write(img, "png", out);
		} catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		return new Thumb(out.toByteArray(), storeId + "-" + store.getPublishedDesignVersion() + "-"
				+ Integer.toHexString(store.getIdentity().getName().hashCode()));
	}

	private static Color color(String hex) {
		try {
			return Color.decode(hex.startsWith("#") ? hex : "#" + hex);
		} catch (RuntimeException ex) {
			return Color.GRAY;
		}
	}

	private static void centered(Graphics2D g, String text, int cx, int y) {
		FontMetrics fm = g.getFontMetrics();
		g.drawString(text, cx - fm.stringWidth(text) / 2, y);
	}

	private static String clip(Graphics2D g, String text, int maxWidth) {
		FontMetrics fm = g.getFontMetrics();
		String t = text == null ? "" : text;
		while (!t.isEmpty() && fm.stringWidth(t) > maxWidth) {
			t = t.substring(0, t.length() - 1);
		}
		return t.length() < (text == null ? 0 : text.length()) ? t.trim() + "…" : t;
	}

	private static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Store not found");
	}
}
