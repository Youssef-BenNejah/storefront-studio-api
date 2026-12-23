package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.store.StoreDocument;
import org.springframework.stereotype.Component;

/** Links to pages of a store for e-mails and sharing: its own domain once that is live, the studio's address before. */
@Component
public class StoreLinks {
	private final AppProperties app;

	public StoreLinks(AppProperties app) {
		this.app = app;
	}

	/** @param path without a leading slash; empty for the home page */
	public String page(StoreDocument store, String path) {
		String base = store.getDomain() != null && store.getDomain().isServedLive()
				? "https://" + store.getDomain().getName()
				: app.getFrontendBaseUrl().replaceAll("/+$", "") + "/site/" + store.getId();
		return path.isEmpty() ? base : base + "/" + path;
	}
}
