package com.attia.advanced_auth_api.domain;

import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.function.BiFunction;
import javax.naming.NameNotFoundException;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;

/**
 * A real lookup through the JDK's DNS provider. {@code @} and {@code www} must both point at this server and at
 * nothing else: a parking record left next to ours would send part of the visitors to the registrar's page.
 */
public class JndiDnsVerifier implements DnsVerifier {
	private final String serverIp;
	private final BiFunction<String, String, List<String>> lookup;

	public JndiDnsVerifier(String serverIp) {
		this(serverIp, JndiDnsVerifier::query);
	}

	/** @param lookup name and record type to the values found; {@code null} when the DNS server did not answer */
	JndiDnsVerifier(String serverIp, BiFunction<String, String, List<String>> lookup) {
		this.serverIp = serverIp;
		this.lookup = lookup;
	}

	@Override
	public Result check(String domain, String dnsToken) {
		if (serverIp == null || serverIp.isBlank()) {
			return new Result(Status.PENDING, "The platform's server address is not set yet (SERVER_IP).");
		}
		String apex = problem("@", domain);
		String www = problem("www", "www." + domain);
		if (apex == null && www == null) {
			return new Result(Status.VERIFIED, "@ and www point to " + serverIp + ".");
		}
		String detail = apex == null ? www : www == null ? apex : apex + " " + www;
		return new Result(apex == null || www == null ? Status.PROPAGATING : Status.PENDING, detail);
	}

	/** What is wrong with one host, in words the owner can act on, or {@code null}. */
	private String problem(String host, String name) {
		List<String> v4 = lookup.apply(name, "A");
		List<String> v6 = lookup.apply(name, "AAAA");
		if (v4 == null || v6 == null) {
			return "The DNS of " + name + " did not answer, we will try again.";
		}
		if (!v4.contains(serverIp)) {
			return v4.isEmpty() ? "No A record found for " + host + "."
					: host + " points to " + String.join(", ", v4) + " instead of " + serverIp + ".";
		}
		List<String> others = v4.stream().filter(ip -> !ip.equals(serverIp)).toList();
		if (!others.isEmpty()) {
			return "Delete the other A record of " + host + " (" + String.join(", ", others) + ").";
		}
		return v6.isEmpty() ? null : "Delete the AAAA record of " + host + " (" + String.join(", ", v6) + ").";
	}

	private static List<String> query(String name, String type) {
		Hashtable<String, String> env = new Hashtable<>();
		env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
		env.put("com.sun.jndi.dns.timeout.initial", "2000");
		env.put("com.sun.jndi.dns.timeout.retries", "2");
		DirContext context = null;
		try {
			context = new InitialDirContext(env);
			Attribute attribute = context.getAttributes(name, new String[] {type}).get(type);
			List<String> found = new ArrayList<>();
			if (attribute != null) {
				NamingEnumeration<?> values = attribute.getAll();
				while (values.hasMore()) {
					found.add(String.valueOf(values.next()).trim());
				}
			}
			return found;
		} catch (NameNotFoundException ex) {
			return List.of();
		} catch (NamingException ex) {
			return null;
		} finally {
			if (context != null) {
				try {
					context.close();
				} catch (NamingException ex) {
					// nothing to release: the lookup itself already finished
				}
			}
		}
	}
}
