package com.attia.advanced_auth_api.media;

import java.util.Optional;

/** Where image bytes live. Local disk today; an S3 / R2 implementation can replace it without touching callers. */
public interface MediaStorage {
	void put(String key, byte[] data);

	Optional<byte[]> get(String key);

	/** Removes every object whose key starts with {@code prefix}. */
	void deletePrefix(String prefix);
}
