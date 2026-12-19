package com.attia.advanced_auth_api.provisioning;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Test seam: makes one provisioning step fail once, so the retry path can be exercised. Nothing in production ever
 * arms it, so {@link #check} is a no-op there.
 */
@Component
public class StepFaultInjector {
	private final Set<String> armed = ConcurrentHashMap.newKeySet();

	public void failOnce(String storeId, String stepId) {
		armed.add(storeId + ":" + stepId);
	}

	/** Throws once for an armed step, then disarms it. */
	public void check(String storeId, String stepId) {
		if (armed.remove(storeId + ":" + stepId)) {
			throw new IllegalStateException("Injected failure in step " + stepId);
		}
	}
}
