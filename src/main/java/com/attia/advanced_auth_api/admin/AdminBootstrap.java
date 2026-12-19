package com.attia.advanced_auth_api.admin;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/** Promotes the verified accounts named in {@code ADMIN_EMAILS} to platform administrators at start-up. */
@Component
public class AdminBootstrap implements ApplicationRunner {
	private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

	private final AppProperties props;
	private final MongoTemplate mongo;

	public AdminBootstrap(AppProperties props, MongoTemplate mongo) {
		this.props = props;
		this.mongo = mongo;
	}

	@Override
	public void run(ApplicationArguments args) {
		for (String raw : props.getAdminEmails()) {
			String email = raw.trim().toLowerCase();
			if (email.isEmpty()) {
				continue;
			}
			long promoted = mongo.updateFirst(Query.query(Criteria.where("email").is(email).and("emailVerified")
					.is(true).and("role").ne(Role.ADMIN.name())), new Update().set("role", Role.ADMIN.name()),
					UserDocument.class).getModifiedCount();
			if (promoted > 0) {
				log.info("Promoted {} to platform administrator", email);
			}
		}
	}
}
