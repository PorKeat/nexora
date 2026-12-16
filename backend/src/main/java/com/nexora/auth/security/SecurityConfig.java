package com.nexora.auth.security;

import com.nexora.common.config.AppProperties;
import com.nexora.common.web.GlobalExceptionHandler;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   TokenAuthenticationFilter tokenAuthenticationFilter,
                                                   CsrfFilter csrfFilter,
                                                   TokenScopeFilter tokenScopeFilter,
                                                   RateLimitFilter rateLimitFilter,
                                                   AppProperties properties,
                                                   ObjectMapper objectMapper) throws Exception {
        SecurityErrorWriter writer = new SecurityErrorWriter(objectMapper);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource(properties)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                    auth.requestMatchers(HttpMethod.POST,
                            "/api/v1/auth/register",
                            "/api/v1/auth/login",
                            "/api/v1/auth/cli/login",
                            "/api/v1/auth/forgot-password",
                            "/api/v1/auth/reset-password").permitAll();
                    auth.requestMatchers(HttpMethod.GET,
                            "/api/v1/auth/oauth2/providers",
                            "/api/v1/auth/oauth2/*",
                            "/api/v1/auth/oauth2/callback/*").permitAll();
                    auth.requestMatchers(HttpMethod.GET, "/api/v1/invitations/*").permitAll();
                    auth.requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll();
                    if (properties.getMetrics().isPublicEndpoint()) {
                        auth.requestMatchers(HttpMethod.GET, "/actuator/prometheus").permitAll();
                    } else {
                        auth.requestMatchers("/actuator/prometheus", "/actuator/metrics/**").denyAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                writer.write(response, 401, "UNAUTHENTICATED", "Authentication is required"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writer.write(response, 403, "FORBIDDEN", "You do not have permission to perform this action")))
                .headers(headers -> {
                    headers.frameOptions(frame -> frame.deny());
                    headers.contentTypeOptions(opt -> {
                    });
                    headers.referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER));
                    if (properties.getCookies().isSecure()) {
                        headers.httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31536000));
                    }
                })
                .addFilterBefore(tokenAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(csrfFilter, TokenAuthenticationFilter.class)
                .addFilterAfter(tokenScopeFilter, CsrfFilter.class)
                .addFilterAfter(rateLimitFilter, TokenScopeFilter.class);
        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource(AppProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> origins = new ArrayList<>();
        origins.add(properties.getAppUrl());
        if (properties.getCorsAllowedOrigins() != null) {
            Arrays.stream(properties.getCorsAllowedOrigins().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(origins::add);
        }
        configuration.setAllowedOrigins(origins.stream().distinct().toList());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-CSRF-Token", "X-Requested-With",
                "X-Request-Id", "If-None-Match", "Accept"));
        configuration.setExposedHeaders(List.of("X-Request-Id", "ETag", "Content-Disposition", "Retry-After"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    // These filters are invoked inside the Spring Security chain only; disable servlet-container auto-registration.
    @Bean
    public FilterRegistrationBean<TokenAuthenticationFilter> disableTokenAuthAutoRegistration(TokenAuthenticationFilter filter) {
        FilterRegistrationBean<TokenAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<CsrfFilter> disableCsrfAutoRegistration(CsrfFilter filter) {
        FilterRegistrationBean<CsrfFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<TokenScopeFilter> disableTokenScopeAutoRegistration(TokenScopeFilter filter) {
        FilterRegistrationBean<TokenScopeFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<RateLimitFilter> disableRateLimitAutoRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
