package com.attia.advanced_auth_api.service;

import com.attia.advanced_auth_api.config.RateLimitRule;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import java.nio.charset.StandardCharsets;
import java.util.OptionalLong;
import org.springframework.stereotype.Service;

/** Redis-backed token buckets (Bucket4j). */
@Service
public class RateLimitService {
	private final ProxyManager<byte[]> proxyManager;

	public RateLimitService(ProxyManager<byte[]> proxyManager) {
		this.proxyManager = proxyManager;
	}

	/**
	 * Consumes one token for {@code subject} under {@code rule}.
	 *
	 * @return empty when allowed, otherwise the number of seconds to wait before retrying
	 */
	public OptionalLong tryConsume(RateLimitRule rule, String subject) {
		BucketConfiguration configuration = BucketConfiguration.builder()
				.addLimit(Bandwidth.classic(rule.capacity(), Refill.greedy(rule.capacity(), rule.window())))
				.build();
		byte[] key = (rule.name() + ":" + subject).getBytes(StandardCharsets.UTF_8);
		Bucket bucket = proxyManager.builder().build(key, configuration);
		ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
		if (probe.isConsumed()) {
			return OptionalLong.empty();
		}
		long seconds = (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L;
		return OptionalLong.of(Math.max(1, seconds));
	}

	/**
	 * Like {@link #tryConsume} but only looks: nothing is consumed. Used where only successful operations should
	 * count against the limit (a rejected request must not use up the quota).
	 *
	 * @return empty when a token is available, otherwise the number of seconds to wait
	 */
	public OptionalLong peek(RateLimitRule rule, String subject) {
		BucketConfiguration configuration = BucketConfiguration.builder()
				.addLimit(Bandwidth.classic(rule.capacity(), Refill.greedy(rule.capacity(), rule.window())))
				.build();
		byte[] key = (rule.name() + ":" + subject).getBytes(StandardCharsets.UTF_8);
		Bucket bucket = proxyManager.builder().build(key, configuration);
		var probe = bucket.estimateAbilityToConsume(1);
		if (probe.canBeConsumed()) {
			return OptionalLong.empty();
		}
		return OptionalLong.of(Math.max(1, (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L));
	}
}
