package com.attia.advanced_auth_api.export;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code export.*}: where the standalone site files that go into the ZIP come from. */
@ConfigurationProperties(prefix = "export")
@Getter
@Setter
public class ExportProperties {
	/**
	 * A folder holding the frontend's {@code public/standalone} build ({@code manifest.json}, {@code index.html},
	 * {@code assets/}). Empty means the copy bundled in the jar ({@code classpath:/standalone}).
	 */
	private String standaloneDir = "";
}
