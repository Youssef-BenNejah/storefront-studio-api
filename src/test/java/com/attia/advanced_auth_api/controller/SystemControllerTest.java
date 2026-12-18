package com.attia.advanced_auth_api.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.attia.advanced_auth_api.config.AppProperties;
import com.attia.advanced_auth_api.filter.JwtAuthenticationFilter;
import com.attia.advanced_auth_api.filter.RateLimitingFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SystemController.class)
@AutoConfigureMockMvc(addFilters = false)
class SystemControllerTest {
	@Autowired
	private MockMvc mockMvc;

	@MockBean
	private AppProperties appProperties;
	@MockBean
	private JwtAuthenticationFilter jwtAuthenticationFilter;
	@MockBean
	private RateLimitingFilter rateLimitingFilter;

	@Test
	void ping_isPublicAndCheap() throws Exception {
		mockMvc.perform(get("/api/v1/ping"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data.time").isNotEmpty());
	}

	@Test
	void version_reportsEnvAndFallsBackWithoutBuildInfo() throws Exception {
		when(appProperties.getEnv()).thenReturn("dev");

		mockMvc.perform(get("/api/v1/version"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.env").value("dev"))
				.andExpect(jsonPath("$.data.version").isNotEmpty())
				.andExpect(jsonPath("$.data.commit").value("unknown"));
	}
}
