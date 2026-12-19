package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobRunner;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreUpdater;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** The two short jobs behind H-07 (DNS check) and H-08 (certificate). Provisioning has its own runner. */
public final class DomainJobRunners {
	private DomainJobRunners() {
	}

	/** H-07: one DNS check; {@code pending -> propagating -> verified}. Not verified yet is a result, not a failure. */
	@Component
	public static class DnsVerifyRunner implements JobRunner {
		private final JobService jobs;
		private final StoreRepository stores;
		private final StoreUpdater updater;
		private final DnsVerifier verifier;

		public DnsVerifyRunner(JobService jobs, StoreRepository stores, StoreUpdater updater, DnsVerifier verifier) {
			this.jobs = jobs;
			this.stores = stores;
			this.updater = updater;
			this.verifier = verifier;
		}

		@Override
		public String type() {
			return JobDocument.DNS_VERIFY;
		}

		@Override
		public void run(JobDocument job) {
			StoreDocument store = stores.findById(job.getStoreId()).orElse(null);
			if (store == null || store.getDomain() == null) {
				jobs.fail(job.getId(), 0, "lookup", "NOT_FOUND", "The store no longer exists");
				return;
			}
			jobs.stepState(job.getId(), 0, JobDocument.STEP_RUNNING, null);
			DnsVerifier.Result result = verifier.check(store.getDomain().getName(), store.getDomain().getDnsToken());
			String status = switch (result.status()) {
				case VERIFIED -> "verified";
				case PROPAGATING -> "propagating";
				default -> "pending";
			};
			Update update = new Update().set("domain.dnsStatus", status);
			if (result.status() == DnsVerifier.Status.VERIFIED) {
				update.set("domain.verifiedAt", Instant.now());
			}
			updater.apply(store.getId(), update);
			jobs.stepState(job.getId(), 0, JobDocument.STEP_DONE, result.detail());
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("dnsStatus", status);
			out.put("detail", result.detail());
			jobs.finish(job.getId(), out);
		}
	}

	/** H-08: orders and installs a certificate (simulated). */
	@Component
	public static class SslRunner implements JobRunner {
		private final JobService jobs;
		private final StoreRepository stores;
		private final StoreUpdater updater;
		private final CertificateIssuer issuer;

		public SslRunner(JobService jobs, StoreRepository stores, StoreUpdater updater, CertificateIssuer issuer) {
			this.jobs = jobs;
			this.stores = stores;
			this.updater = updater;
			this.issuer = issuer;
		}

		@Override
		public String type() {
			return JobDocument.SSL;
		}

		@Override
		public void run(JobDocument job) {
			StoreDocument store = stores.findById(job.getStoreId()).orElse(null);
			if (store == null || store.getDomain() == null) {
				jobs.fail(job.getId(), 0, "order", "NOT_FOUND", "The store no longer exists");
				return;
			}
			jobs.stepState(job.getId(), 0, JobDocument.STEP_DONE, "Order placed for " + store.getDomain().getName());
			jobs.stepState(job.getId(), 1, JobDocument.STEP_RUNNING, null);
			CertificateIssuer.Certificate certificate = issuer.issue(store.getDomain().getName());
			updater.apply(store.getId(), new Update().set("domain.sslStatus", "issued")
					.set("domain.sslIssuedAt", certificate.issuedAt()));
			jobs.stepState(job.getId(), 1, JobDocument.STEP_DONE, "Serial " + certificate.serial());
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("sslStatus", "issued");
			out.put("issuer", certificate.issuer());
			out.put("expiresAt", certificate.expiresAt().toString());
			jobs.finish(job.getId(), out);
		}
	}
}
