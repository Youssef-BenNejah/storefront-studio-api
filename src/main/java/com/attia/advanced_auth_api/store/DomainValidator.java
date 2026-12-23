package com.attia.advanced_auth_api.store;

import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.reference.ReferenceData;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Port of {@code validateDomain} ({@code lib/domain/validators.ts}); rules in BACKEND-API.md section 8. */
@Component
public class DomainValidator {
	private static final Pattern IPV4 = Pattern.compile("^(?:\\d{1,3}\\.){3}\\d{1,3}$");
	private static final Pattern FQDN = Pattern.compile(
			"^(?=.{4,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

	private final ReferenceData reference;

	public DomainValidator(ReferenceData reference) {
		this.reference = reference;
	}

	/**
	 * @param valid whether the domain can be used
	 * @param code {@code DOMAIN_INVALID} / {@code DOMAIN_BLOCKED} when invalid
	 * @param message human-readable explanation (same texts as the frontend)
	 * @param domain the normalised domain when valid
	 */
	public record Result(boolean valid, String code, String message, String domain) {
	}

	public static String normalize(String value) {
		// "www.shop.com" is the shop.com store: both names are served, and stores are looked up without the www
		return value == null ? "" : value.trim().toLowerCase().replaceFirst("^https?://", "").replaceFirst("/$", "")
				.replaceFirst("^www\\.(?=[^.]+\\.)", "");
	}

	public Result validate(String value) {
		String domain = normalize(value);
		if (domain.isEmpty()) {
			return new Result(false, ErrorCode.DOMAIN_INVALID, "Enter the domain you purchased.", null);
		}
		if (IPV4.matcher(domain).matches()) {
			return new Result(false, ErrorCode.DOMAIN_INVALID, "Use a domain name, not an IP address.", null);
		}
		for (String platform : reference.blockedDomains()) {
			if (domain.equals(platform) || domain.endsWith("." + platform)) {
				return new Result(false, ErrorCode.DOMAIN_BLOCKED,
						"Please use your own purchased domain, not a platform subdomain.", null);
			}
		}
		if (domain.split("\\.").length < 2 || !FQDN.matcher(domain).matches()) {
			return new Result(false, ErrorCode.DOMAIN_INVALID, "Enter a valid domain such as roseparfum.com.", null);
		}
		return new Result(true, null, domain.endsWith(".tn")
				? ".tn domains need a Tunisian owner. Make sure the registrar account is in your name."
				: "Domain format valid, ready to connect.", domain);
	}
}
