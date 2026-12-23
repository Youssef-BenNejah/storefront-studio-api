package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.provisioning.JobDocument;
import com.attia.advanced_auth_api.provisioning.JobRunner;
import com.attia.advanced_auth_api.provisioning.JobService;
import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreRepository;
import com.attia.advanced_auth_api.store.StoreUpdater;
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
		private final DomainConnector connector;

		public DnsVerifyRunner(JobService jobs, StoreRepository stores, DomainConnector connector) {
			this.jobs = jobs;
			this.stores = stores;
			this.connector = connector;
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
			DnsVerifier.Result result = connector.check(store);
			String status = switch (result.status()) {
				case VERIFIED -> "verified";
				case PROPAGATING -> "propagating";
				default -> "pending";
			};
			jobs.stepState(job.getId(), 0, JobDocument.STEP_DONE, result.detail());
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("dnsStatus", status);
			out.put("detail", result.detail());
			jobs.finish(job.getId(), out);
		}
	}

	/** H-08: orders and installs a certificate. */
	@Component
	public static class SslRunner implements JobRunner {
		private final JobService jobs;
		private final StoreRepository stores;
		private final StoreUpdater updater;
		private final CertificateIssuer issuer;
		private final DomainProperties properties;

		public SslRunner(JobService jobs, StoreRepository stores, StoreUpdater updater, CertificateIssuer issuer,
				DomainProperties properties) {
			this.jobs = jobs;
			this.stores = stores;
			this.updater = updater;
			this.issuer = issuer;
			this.properties = properties;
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
			String name = store.getDomain().getName();
			CertificateIssuer.Certificate certificate;
			try {
				certificate = issuer.issue(name);
			} catch (CertificateIssuer.CertificateException ex) {
				jobs.fail(job.getId(), 1, "issue", "CERTIFICATE_NOT_READY", ex.getMessage());
				return;
			}
			updater.applyToDomain(store.getId(), name, new Update().set("domain.sslStatus", "issued")
					.set("domain.sslIssuedAt", certificate.issuedAt()).set("domain.live", properties.isReal()));
			jobs.stepState(job.getId(), 1, JobDocument.STEP_DONE, "Serial " + certificate.serial());
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("sslStatus", "issued");
			out.put("issuer", certificate.issuer());
			out.put("expiresAt", certificate.expiresAt().toString());
			jobs.finish(job.getId(), out);
		}
	}
}
