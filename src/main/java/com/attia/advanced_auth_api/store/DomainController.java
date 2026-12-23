package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.domain.DomainProperties;
import com.attia.advanced_auth_api.domain.DomainRecords;
import com.attia.advanced_auth_api.dto.ApiResponse;
import java.util.List;
import lombok.Data;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** H-01: format check of a domain before the wizard connects it (BACKEND-API.md section 5.H). */
@RestController
@RequestMapping("/api/v1/domains")
public class DomainController {
	private final DomainValidator validator;
	private final StoreRepository stores;
	private final DomainProperties properties;

	public DomainController(DomainValidator validator, StoreRepository stores,
			DomainProperties properties) {
		this.validator = validator;
		this.stores = stores;
		this.properties = properties;
	}

	@Data
	public static class ValidateDomainRequest {
		private String domain;
	}

	public record DnsRecord(String type, String host, String value) {
	}

	/** {@code available} is false when another live store already uses the domain. */
	public record ValidateDomainResponse(boolean valid, String code, String message, String domain,
			Boolean available, List<DnsRecord> dnsRecords) {
	}

	@PostMapping("/validate")
	public ResponseEntity<ApiResponse<ValidateDomainResponse>> validate(@RequestBody ValidateDomainRequest request) {
		DomainValidator.Result result = validator.validate(request.getDomain());
		if (!result.valid()) {
			return ResponseEntity.ok(ApiResponse.success("OK", new ValidateDomainResponse(false, result.code(),
					result.message(), null, null, List.of())));
		}
		boolean available = !stores.existsByDomainKey(result.domain());
		String message = available ? result.message() : "This domain is already connected to another store.";
		return ResponseEntity.ok(ApiResponse.success("OK", new ValidateDomainResponse(true, null, message,
				result.domain(), available, records())));
	}

	/** What the owner adds at the registrar; {@code configured} is false until SERVER_IP is set. */
	public record DnsSetup(boolean configured, List<DnsRecord> records) {
	}

	@GetMapping("/dns-records")
	public ResponseEntity<ApiResponse<DnsSetup>> dnsRecords() {
		return ResponseEntity.ok(ApiResponse.success("OK", new DnsSetup(properties.isReal(), records())));
	}

	private List<DnsRecord> records() {
		return DomainRecords.forDomain(null, properties.recordValue()).stream()
				.map(r -> new DnsRecord(r.type(), r.host(), r.value())).toList();
	}
}
