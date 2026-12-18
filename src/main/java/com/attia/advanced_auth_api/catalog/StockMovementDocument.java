package com.attia.advanced_auth_api.catalog;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One line of the stock history (M-08 writes it, M-13 reads it). */
@Document(collection = "stock_movements")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StockMovementDocument {
	@Id
	private String id;
	private String storeId;
	private String productId;
	private int before;
	private int after;
	private int delta;
	private String reason;
	private String actorId;
	private Instant at;
}
