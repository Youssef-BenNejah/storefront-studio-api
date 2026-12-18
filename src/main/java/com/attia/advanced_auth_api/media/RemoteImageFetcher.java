package com.attia.advanced_auth_api.media;

/** Downloads the bytes of a remote image for J-08. An interface so tests can answer without the network. */
public interface RemoteImageFetcher {
	/** @return the body and the Content-Type the remote server declared */
	Fetched fetch(java.net.URI uri, long maxBytes);

	record Fetched(byte[] data, String contentType) {
	}
}
