package com.attia.advanced_auth_api.provisioning;

import com.attia.advanced_auth_api.provisioning.JobService.StepDef;
import com.attia.advanced_auth_api.store.StoreDocument;
import java.util.List;

/** The 12 provisioning steps (ids and labels mirror {@code platform/pipeline.ts}). */
public final class ProvisioningSteps {
	public static final List<String> IDS = List.of("validate", "workspace", "design", "pages", "catalog", "admin-ui",
			"account", "dns", "tls", "redirects", "health", "live");

	private ProvisioningSteps() {
	}

	public static List<StepDef> definitions(StoreDocument store, long products, long categories) {
		String domain = store.getDomain() == null ? "" : store.getDomain().getName();
		return List.of(
				new StepDef("validate", "Validating your configuration"),
				new StepDef("workspace", "Creating your store workspace"),
				new StepDef("design", "Applying your design system (palette, fonts, components)"),
				new StepDef("pages", "Generating homepage and page layouts"),
				new StepDef("catalog", "Importing demo catalog (" + products + " products, " + categories
						+ " categories)"),
				new StepDef("admin-ui", "Creating your admin dashboard"),
				new StepDef("account", "Creating your admin account"),
				new StepDef("dns", "Connecting your domain " + domain),
				new StepDef("tls", "Issuing HTTPS certificate (Let's Encrypt)"),
				new StepDef("redirects", "Configuring redirects (www \u2192 apex, http \u2192 https)"),
				new StepDef("health", "Running final health checks (homepage, cart, checkout, admin)"),
				new StepDef("live", "Your store is live \uD83C\uDF89"));
	}
}
