package com.attia.advanced_auth_api.domain;

import com.attia.advanced_auth_api.store.StoreDocument;
import com.attia.advanced_auth_api.store.StoreUpdater;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes a domain from "the owner is still editing their DNS" to "live over HTTPS" without anybody clicking: a sweep
 * checks the domains that are not live yet, and H-07 runs the same check on demand.
 */
@Component
public class DomainConnector {
	private static final Logger log = LoggerFactory.getLogger(DomainConnector.class);
	/** Domains per sweep, the longest unchecked first. */
	private static final int BATCH = 25;

	private final DomainProperties properties;
	private final DnsVerifier verifier;
	private final CertificateIssuer issuer;
	private final StoreUpdater updater;
	private final MongoTemplate mongo;

	public DomainConnector(DomainProperties properties, DnsVerifier verifier, CertificateIssuer issuer,
			StoreUpdater updater, MongoTemplate mongo) {
		this.properties = properties;
		this.verifier = verifier;
		this.issuer = issuer;
		this.updater = updater;
		this.mongo = mongo;
	}

	@Scheduled(fixedDelayString = "${domains.check-ms:120000}", initialDelayString = "${domains.check-ms:120000}")
	public void sweep() {
		if (!properties.isReal()) {
			return;
		}
		Query waiting = Query.query(Criteria.where("status").is(StoreDocument.LIVE).and("domain.mode")
				.in("bought-elsewhere", "bought-through-platform").and("domain.live").ne(true))
				.with(Sort.by("domain.checkedAt")).limit(BATCH);
		List<StoreDocument> stores = mongo.find(waiting, StoreDocument.class);
		for (StoreDocument store : stores) {
			try {
				check(store);
			} catch (RuntimeException ex) {
				log.warn("Domain check of store {} failed: {}", store.getId(), ex.toString());
			}
		}
	}

	/** One DNS check; with real DNS in place it also gets the certificate and marks the domain live. */
	public DnsVerifier.Result check(StoreDocument store) {
		StoreDocument.Domain domain = store.getDomain();
		DnsVerifier.Result dns = verifier.check(domain.getName(), domain.getDnsToken());
		boolean verified = dns.status() == DnsVerifier.Status.VERIFIED;
		String status = switch (dns.status()) {
			case VERIFIED -> "verified";
			case PROPAGATING -> "propagating";
			default -> "pending";
		};
		String detail = dns.detail();
		Update update = new Update().set("domain.dnsStatus", status);
		boolean changed = !status.equals(domain.getDnsStatus());
		if (verified && (changed || domain.getVerifiedAt() == null)) {
			update.set("domain.verifiedAt", Instant.now());
			changed = true;
		}
		if (properties.isReal()) {
			boolean live = false;
			if (verified) {
				try {
					CertificateIssuer.Certificate certificate = issuer.issue(domain.getName());
					update.set("domain.sslStatus", "issued").set("domain.sslIssuedAt", certificate.issuedAt());
					live = true;
				} catch (CertificateIssuer.CertificateException ex) {
					log.info("{}: {}", ex.getMessage(), String.valueOf(ex.getCause()));
					detail += " The HTTPS certificate is not ready yet, we keep trying.";
				}
			}
			if (!live) {
				update.set("domain.sslStatus", "pending").unset("domain.sslIssuedAt");
			}
			update.set("domain.live", live);
			changed |= live != domain.isServedLive();
		}
		update.set("domain.detail", detail);
		if (changed || !Objects.equals(detail, domain.getDetail())) {
			updater.applyToDomain(store.getId(), domain.getName(), update);
		}
		// by collection name, because Spring raises the version of a mapped class by itself: a check that found nothing
		// new must not make an open admin form stale
		mongo.updateFirst(Query.query(Criteria.where("_id").is(store.getId())),
				new Update().set("domain.checkedAt", Instant.now()), mongo.getCollectionName(StoreDocument.class));
		return new DnsVerifier.Result(dns.status(), detail);
	}
}
