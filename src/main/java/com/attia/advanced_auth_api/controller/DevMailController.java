package com.attia.advanced_auth_api.controller;

import com.attia.advanced_auth_api.dto.ApiResponse;
import com.attia.advanced_auth_api.exception.ApiException;
import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.service.LoggingMailService;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dev-only mailbox so automated runs (Postman, browser checks) can read the link a real inbox would receive.
 * The bean exists only under the {@code dev} profile; in any other environment the route does not exist.
 */
@RestController
@Profile("dev")
@RequestMapping("/api/v1/dev/mail")
public class DevMailController {
	private final LoggingMailService mailService;

	public DevMailController(LoggingMailService mailService) {
		this.mailService = mailService;
	}

	/** @param kind {@code password-reset} or {@code email-verification} */
	@GetMapping("/latest")
	public ResponseEntity<ApiResponse<Map<String, String>>> latest(
			@RequestParam String to,
			@RequestParam String kind) {
		LoggingMailService.SentMail mail = mailService.latest(to, kind)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "No such mail"));
		String link = mail.link();
		String token = link.substring(link.indexOf("token=") + "token=".length());
		return ResponseEntity.ok(ApiResponse.success("Mail", Map.of("to", mail.to(), "link", link, "token", token)));
	}
}
