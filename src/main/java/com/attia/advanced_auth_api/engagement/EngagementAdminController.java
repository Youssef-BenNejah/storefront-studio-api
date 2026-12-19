package com.attia.advanced_auth_api.engagement;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.dto.PageRequestParams;
import com.attia.advanced_auth_api.dto.PageResponse;
import com.attia.advanced_auth_api.engagement.ContactService.MessageView;
import com.attia.advanced_auth_api.engagement.NewsletterService.SubscriberView;
import com.attia.advanced_auth_api.engagement.ReviewService.AdminReview;
import com.attia.advanced_auth_api.store.StoreAccessService;
import com.attia.advanced_auth_api.store.StoreRole;
import com.attia.advanced_auth_api.util.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin side of the engagement features: review moderation, newsletter list and contact inbox (MANAGER+). */
@RestController
@RequestMapping("/api/v1/stores/{storeId}")
public class EngagementAdminController {
	public record StatusBody(String status) {
	}

	private final StoreAccessService access;
	private final ReviewService reviews;
	private final NewsletterService newsletter;
	private final ContactService contact;
	private final org.springframework.data.mongodb.core.MongoTemplate mongo;

	public EngagementAdminController(StoreAccessService access, ReviewService reviews, NewsletterService newsletter,
			ContactService contact, org.springframework.data.mongodb.core.MongoTemplate mongo) {
		this.access = access;
		this.reviews = reviews;
		this.newsletter = newsletter;
		this.contact = contact;
		this.mongo = mongo;
	}

	private String require(String storeId, Authentication authentication) {
		access.require(storeId, ((AuthenticatedUser) authentication.getPrincipal()).getId(), StoreRole.MANAGER);
		return ((AuthenticatedUser) authentication.getPrincipal()).getId();
	}

	/** Numbers for the sidebar badges: what is waiting for the team. */
	@GetMapping("/inbox/summary")
	public ResponseEntity<ApiResponse<Map<String, Object>>> summary(@PathVariable String storeId,
			Authentication authentication) {
		require(storeId, authentication);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("pendingReviews", reviews.pendingCount(storeId));
		out.put("newMessages", mongo.count(org.springframework.data.mongodb.core.query.Query.query(
				org.springframework.data.mongodb.core.query.Criteria.where("storeId").is(storeId).and("status")
						.is(ContactMessageDocument.NEW)), ContactMessageDocument.class));
		out.put("subscribers", mongo.count(org.springframework.data.mongodb.core.query.Query.query(
				org.springframework.data.mongodb.core.query.Criteria.where("storeId").is(storeId).and("status")
						.is(NewsletterSubscriberDocument.CONFIRMED)), NewsletterSubscriberDocument.class));
		return ResponseEntity.ok(ApiResponse.success("OK", out));
	}

	// ------------------------------------------------------------------ reviews

	@GetMapping("/reviews")
	public ResponseEntity<ApiResponse<PageResponse<AdminReview>>> reviews(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "productId", required = false) String productId, PageRequestParams params,
			Authentication authentication) {
		require(storeId, authentication);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(reviews.adminList(storeId, status,
				productId, params.toPageable()))));
	}

	@PatchMapping("/reviews/{id}")
	public ResponseEntity<ApiResponse<AdminReview>> moderate(@PathVariable String storeId, @PathVariable String id,
			@RequestBody StatusBody body, Authentication authentication, HttpServletRequest request) {
		String userId = require(storeId, authentication);
		return ResponseEntity.ok(ApiResponse.success("OK", reviews.moderate(storeId, userId, id, body.status(),
				ip(request), request.getHeader("User-Agent"))));
	}

	@DeleteMapping("/reviews/{id}")
	public ResponseEntity<Void> deleteReview(@PathVariable String storeId, @PathVariable String id,
			Authentication authentication, HttpServletRequest request) {
		String userId = require(storeId, authentication);
		reviews.delete(storeId, userId, id, ip(request), request.getHeader("User-Agent"));
		return ResponseEntity.noContent().build();
	}

	// ------------------------------------------------------------------ newsletter

	@GetMapping("/newsletter/subscribers")
	public ResponseEntity<ApiResponse<PageResponse<SubscriberView>>> subscribers(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status,
			@RequestParam(name = "q", required = false) String q, PageRequestParams params,
			Authentication authentication) {
		require(storeId, authentication);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(newsletter.list(storeId, status, q,
				params.toPageable()))));
	}

	@GetMapping("/newsletter/subscribers/export")
	public ResponseEntity<byte[]> exportSubscribers(@PathVariable String storeId, Authentication authentication) {
		require(storeId, authentication);
		return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"subscribers.csv\"")
				.body(newsletter.exportConfirmed(storeId));
	}

	@DeleteMapping("/newsletter/subscribers/{id}")
	public ResponseEntity<Void> deleteSubscriber(@PathVariable String storeId, @PathVariable String id,
			Authentication authentication) {
		require(storeId, authentication);
		newsletter.delete(storeId, id);
		return ResponseEntity.noContent().build();
	}

	// ------------------------------------------------------------------ contact inbox

	@GetMapping("/contact-messages")
	public ResponseEntity<ApiResponse<PageResponse<MessageView>>> messages(@PathVariable String storeId,
			@RequestParam(name = "status", required = false) String status, PageRequestParams params,
			Authentication authentication) {
		require(storeId, authentication);
		return ResponseEntity.ok(ApiResponse.success("OK", PageResponse.of(contact.list(storeId, status,
				params.toPageable()))));
	}

	@PatchMapping("/contact-messages/{id}")
	public ResponseEntity<ApiResponse<MessageView>> setMessageStatus(@PathVariable String storeId,
			@PathVariable String id, @RequestBody StatusBody body, Authentication authentication) {
		require(storeId, authentication);
		return ResponseEntity.ok(ApiResponse.success("OK", contact.setStatus(storeId, id, body.status())));
	}

	@DeleteMapping("/contact-messages/{id}")
	public ResponseEntity<Void> deleteMessage(@PathVariable String storeId, @PathVariable String id,
			Authentication authentication) {
		require(storeId, authentication);
		contact.delete(storeId, id);
		return ResponseEntity.noContent().build();
	}

	private static String ip(HttpServletRequest request) {
		String forwarded = request.getHeader("X-Forwarded-For");
		return forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
	}
}
