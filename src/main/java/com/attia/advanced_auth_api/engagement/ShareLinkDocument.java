package com.attia.advanced_auth_api.engagement;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** {@code share_links}: the short code of a product page (T-57). One per product; unique on {@code code}. */
@Document(collection = "share_links")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ShareLinkDocument {
	@Id
	private String id;
	private String storeId;
	private String productId;
	private String code;
	private Instant createdAt;
}
