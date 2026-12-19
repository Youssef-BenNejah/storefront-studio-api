package com.attia.advanced_auth_api.provisioning;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.Data;

/** Response shapes of G-01 … G-07. */
public final class ProvisioningDtos {
	private ProvisioningDtos() {
	}

	public record StepView(String id, String label, String state, String detail) {
	}

	public record LogLine(String line, String level, Instant at) {
	}

	public record SectionView(String id, boolean enabled, int variant) {
	}

	public record Blueprint(List<String> pages, List<SectionView> sections, int productCount,
			List<String> paletteSwatches) {
	}

	public record ErrorView(String stepId, String code, String message) {
	}

	/** G-01. {@code options} are the demo toggles of G-07. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ProvisioningView(String jobId, String state, List<StepView> steps, List<LogLine> logTail,
			Blueprint blueprint, Boolean delayNotice, ErrorView error, boolean simulateDnsDelay) {
	}

	/** G-06. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record JobView(String id, String type, String state, List<StepView> steps, Map<String, Object> result,
			ErrorView error, Instant createdAt, Instant finishedAt) {
	}

	@Data
	public static class OptionsRequest {
		private Boolean simulateDnsDelay;
	}
}
