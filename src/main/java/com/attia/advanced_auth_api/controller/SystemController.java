package com.attia.advanced_auth_api.controller;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.dto.ApiResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** W-05 / W-06: cheap public endpoints for the frontend's "backend reachable" check. */
@RestController
@RequestMapping("/api/v1")
public class SystemController {
	private final ObjectProvider<BuildProperties> buildProperties;
	private final AppProperties appProperties;
	private final String commit;

	public SystemController(
			ObjectProvider<BuildProperties> buildProperties,
			AppProperties appProperties,
			@Value("${app.commit:unknown}") String commit) {
		this.buildProperties = buildProperties;
		this.appProperties = appProperties;
		this.commit = commit;
	}

	@GetMapping("/version")
	public ResponseEntity<ApiResponse<Map<String, Object>>> version() {
		BuildProperties build = buildProperties.getIfAvailable();
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("version", build == null ? "dev" : build.getVersion());
		data.put("commit", commit);
		data.put("builtAt", build == null || build.getTime() == null ? null : build.getTime());
		data.put("env", appProperties.getEnv());
		return ResponseEntity.ok(ApiResponse.success("Version", data));
	}

	@GetMapping("/ping")
	public ResponseEntity<ApiResponse<Map<String, Object>>> ping() {
		return ResponseEntity.ok(ApiResponse.success("pong", Map.of("time", Instant.now())));
	}
}
