package com.attia.advanced_auth_api.media;

import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code media.*}: where uploads live on disk and which remote hosts J-08 may import from. */
@ConfigurationProperties(prefix = "media")
@Getter
@Setter
public class MediaProperties {
	/** Root folder of the local-disk storage. */
	private String dir = "./data/media";
	/** Prefix for the public url of an asset, e.g. {@code http://localhost:8090}. No trailing slash. */
	private String baseUrl = "http://localhost:8090";
	private long maxBytes = 5L * 1024 * 1024;
	private int maxDimension = 6000;
	private List<String> importHosts = List.of("cdn.dummyjson.com", "covers.openlibrary.org",
			"upload.wikimedia.org");
}
