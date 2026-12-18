package com.attia.advanced_auth_api.config;

import com.attia.advanced_auth_api.exception.ErrorCode;
import com.attia.advanced_auth_api.exception.ProblemSupport;
import com.attia.advanced_auth_api.filter.JwtAuthenticationFilter;
import com.attia.advanced_auth_api.filter.RateLimitingFilter;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {
	@Bean
	public PasswordEncoder passwordEncoder(SecurityProperties properties) {
		return new BCryptPasswordEncoder(properties.getBcryptStrength());
	}

	@Bean
	public UserDetailsService actuatorUserDetailsService(ActuatorProperties properties, PasswordEncoder passwordEncoder) {
		return new InMemoryUserDetailsManager(User.withUsername(properties.getUsername())
				.password(passwordEncoder.encode(properties.getPassword()))
				.roles("ACTUATOR")
				.build());
	}

	@Bean
	public AuthenticationEntryPoint restAuthenticationEntryPoint() {
		return (request, response, authException) -> ProblemSupport.write(
				request, response, 401, ErrorCode.UNAUTHENTICATED, "Authentication required", null);
	}

	@Bean
	public AccessDeniedHandler restAccessDeniedHandler() {
		return (request, response, accessDeniedException) -> ProblemSupport.write(
				request, response, 403, ErrorCode.FORBIDDEN, "Access denied", null);
	}

	@Bean
	public CorsConfigurationSource corsConfigurationSource(SecurityProperties properties) {
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(properties.getAllowedOrigins());
		config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "X-Request-Id",
				"Idempotency-Key", "If-Match", "X-Store-Domain", "Accept-Language"));
		config.setExposedHeaders(List.of("X-Request-Id", "Retry-After", "ETag"));
		config.setAllowCredentials(true);
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);
		return source;
	}

	@Bean
	@Order(1)
	public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
		http.securityMatcher("/actuator/**")
				.csrf(csrf -> csrf.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/actuator/health", "/actuator/info").permitAll()
						.anyRequest().authenticated())
				.httpBasic(Customizer.withDefaults());
		return http.build();
	}

	@Bean
	@Order(2)
	public SecurityFilterChain apiSecurityFilterChain(
			HttpSecurity http,
			JwtAuthenticationFilter jwtAuthenticationFilter,
			RateLimitingFilter rateLimitingFilter,
			CorsConfigurationSource corsConfigurationSource,
			AuthenticationEntryPoint restAuthenticationEntryPoint,
			AccessDeniedHandler restAccessDeniedHandler) throws Exception {
		http.csrf(csrf -> csrf.disable())
				.cors(cors -> cors.configurationSource(corsConfigurationSource))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/register").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/refresh").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/forgot-password").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/reset-password").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/verify-email").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/v1/version", "/api/v1/ping").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/v1/reference/**").permitAll()
						// uploaded images: public, unguessable ids, served immutable
						.requestMatchers(HttpMethod.GET, "/media/**").permitAll()
						// the controller behind this route only exists under the dev profile
						.requestMatchers(HttpMethod.GET, "/api/v1/dev/mail/**").permitAll()
						.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/api-docs/**").permitAll()
						.anyRequest().authenticated())
				.exceptionHandling(exceptions -> exceptions
						.authenticationEntryPoint(restAuthenticationEntryPoint)
						.accessDeniedHandler(restAccessDeniedHandler))
				.headers(headers -> {
					headers.frameOptions(frame -> frame.deny());
					headers.contentTypeOptions(Customizer.withDefaults());
					headers.referrerPolicy(referrer -> referrer
							.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER));
					headers.httpStrictTransportSecurity(hsts -> hsts
							.includeSubDomains(true)
							.maxAgeInSeconds(31536000));
					headers.contentSecurityPolicy(csp -> csp
							.policyDirectives("default-src 'self'"));
				});

		http.addFilterBefore(rateLimitingFilter, UsernamePasswordAuthenticationFilter.class);
		http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
		return http.build();
	}
}
