package com.attia.advanced_auth_api.domain;

import java.util.Hashtable;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A real lookup through the JDK's DNS provider: the apex A record, the www CNAME and the ownership TXT. */
public class JndiDnsVerifier implements DnsVerifier {
	private static final Logger log = LoggerFactory.getLogger(JndiDnsVerifier.class);

	@Override
	public Result check(String domain, String dnsToken) {
		boolean a = has(domain, "A", DomainRecords.APEX_IP);
		boolean cname = has("www." + domain, "CNAME", DomainRecords.WWW_TARGET);
		boolean txt = dnsToken == null || dnsToken.isBlank()
				|| has(DomainRecords.TXT_HOST + "." + domain, "TXT", dnsToken);
		String detail = "A " + (a ? "ok" : "missing") + ", CNAME www " + (cname ? "ok" : "missing") + ", TXT "
				+ (txt ? "ok" : "missing");
		if (a && cname && txt) {
			return new Result(Status.VERIFIED, detail);
		}
		return new Result(a || cname || txt ? Status.PROPAGATING : Status.PENDING, detail);
	}

	private static boolean has(String name, String type, String wanted) {
		Hashtable<String, String> env = new Hashtable<>();
		env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
		env.put("com.sun.jndi.dns.timeout.initial", "2000");
		env.put("com.sun.jndi.dns.timeout.retries", "1");
		DirContext context = null;
		try {
			context = new InitialDirContext(env);
			Attributes attributes = context.getAttributes(name, new String[] {type});
			Attribute attribute = attributes.get(type);
			if (attribute == null) {
				return false;
			}
			NamingEnumeration<?> values = attribute.getAll();
			while (values.hasMore()) {
				String value = String.valueOf(values.next()).replace("\"", "").trim();
				if (value.equalsIgnoreCase(wanted) || value.equalsIgnoreCase(wanted + ".")) {
					return true;
				}
			}
			return false;
		} catch (NamingException ex) {
			log.debug("DNS lookup {} {} failed: {}", type, name, ex.getMessage());
			return false;
		} finally {
			if (context != null) {
				try {
					context.close();
				} catch (NamingException ex) {
					log.trace("close failed", ex);
				}
			}
		}
	}
}
