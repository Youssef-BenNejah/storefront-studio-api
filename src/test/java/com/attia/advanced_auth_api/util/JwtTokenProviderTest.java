package com.attia.advanced_auth_api.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.attia.advanced_auth_api.config.JwtProperties;
import com.attia.advanced_auth_api.document.Role;
import com.attia.advanced_auth_api.document.UserDocument;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JwtTokenProviderTest {
	private JwtTokenProvider provider;
	private UserDocument user;

	@BeforeEach
	void setUp() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair pair = generator.generateKeyPair();
		JwtProperties properties = new JwtProperties();
		properties.setPrivateKey(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
		properties.setPublicKey(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
		properties.setAccessTokenExpiry(900_000L);
		properties.setRefreshTokenExpiry(604_800_000L);
		provider = new JwtTokenProvider(properties);
		provider.initKeys();
		user = UserDocument.builder().id("user-1").email("a@b.co").role(Role.USER).build();
	}

	@Test
	void refreshTokensIssuedInTheSameSecondAreStillDistinct() {
		// the refresh_tokens collection has a unique index on the token hash: a login immediately followed by a
		// refresh used to produce an identical JWT and fail with a duplicate key error (HTTP 500)
		String first = provider.generateRefreshToken(user);
		String second = provider.generateRefreshToken(user);

		assertThat(first).isNotEqualTo(second);
		assertThat(provider.getTokenType(first)).isEqualTo("refresh");
		assertThat(provider.getSubject(second)).isEqualTo("user-1");
	}

	@Test
	void accessTokensAreDistinctToo() {
		assertThat(provider.generateAccessToken(user)).isNotEqualTo(provider.generateAccessToken(user));
	}
}
