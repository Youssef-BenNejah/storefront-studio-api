package com.attia.advanced_auth_api.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The prebuilt static storefront + admin that every exported ZIP contains (frontend {@code build:standalone}). */
@Component
public class StandaloneBundle {
	private static final Logger log = LoggerFactory.getLogger(StandaloneBundle.class);
	private static final Pattern ADMIN_ASSET = Pattern.compile(
			"^assets/(AdminApp|Overview|Orders|Products|Catalog|Settings|Appearance|shared)-.*");

	private final ExportProperties properties;
	private final ObjectMapper mapper;

	public StandaloneBundle(ExportProperties properties, ObjectMapper mapper) {
		this.properties = properties;
		this.mapper = mapper;
	}

	/** File name to bytes; empty when no standalone build is available (the ZIP then holds config and docs only). */
	public Map<String, byte[]> files(boolean includeAdmin) {
		Map<String, byte[]> out = new LinkedHashMap<>();
		try {
			List<String> names = manifest();
			for (String name : names) {
				if (name.contains("..") || name.startsWith("/")) {
					continue;
				}
				if (!includeAdmin && ADMIN_ASSET.matcher(name).matches()) {
					continue;
				}
				byte[] bytes = read(name);
				if (bytes != null) {
					out.put(name, bytes);
				}
			}
		} catch (IOException ex) {
			log.warn("The standalone build could not be read: {}", ex.getMessage());
			out.clear();
		}
		return out;
	}

	private List<String> manifest() throws IOException {
		byte[] raw = read("manifest.json");
		if (raw == null) {
			return List.of();
		}
		JsonNode node = mapper.readTree(raw).path("files");
		List<String> names = new ArrayList<>();
		node.forEach(n -> names.add(n.asText()));
		return names;
	}

	private byte[] read(String name) throws IOException {
		String dir = properties.getStandaloneDir();
		if (dir != null && !dir.isBlank()) {
			Path root = Path.of(dir).toAbsolutePath().normalize();
			Path file = root.resolve(name).normalize();
			return file.startsWith(root) && Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
		}
		ClassPathResource resource = new ClassPathResource("standalone/" + name);
		if (!resource.exists()) {
			return null;
		}
		try (InputStream in = resource.getInputStream()) {
			return in.readAllBytes();
		}
	}
}
