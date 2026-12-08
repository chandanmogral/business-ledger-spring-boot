package com.loctell.businessledger.server.shared.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import com.loctell.businessledger.server.identity.api.LocalBootstrapPasskeyController;
import com.loctell.businessledger.server.shared.errors.ApiErrorResponse;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Instant;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            AuthRateLimitFilter authRateLimitFilter,
            SecurityProperties securityProperties,
            ObjectMapper objectMapper)
            throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> {
                    if (securityProperties.cors().enabled()) {
                        cors.configurationSource(corsConfigurationSource(securityProperties));
                    } else {
                        cors.disable();
                    }
                })
                .authorizeHttpRequests(auth -> auth
                        // Streaming responses (CSV export download) dispatch again as ASYNC.
                        // The JWT filter does not run on that dispatch, and the original request was already authenticated.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC)
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/health")
                        .permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/passkey/authenticate/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/password/login")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/token/refresh")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/passkey/local-bootstrap/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/invitation/onboard/**")
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, exception) ->
                                writeJsonError(objectMapper, response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeJsonError(objectMapper, response, HttpServletResponse.SC_FORBIDDEN, "Forbidden")))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable());
        http.addFilterBefore(authRateLimitFilter, UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static CorsConfigurationSource corsConfigurationSource(SecurityProperties securityProperties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(securityProperties.cors().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Origin",
                LocalBootstrapPasskeyController.BOOTSTRAP_TOKEN_HEADER,
                com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService
                        .INVITATION_TOKEN_HEADER));
        cors.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }

    private static void writeJsonError(
            ObjectMapper objectMapper, HttpServletResponse response, int status, String error) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiErrorResponse body =
                new ApiErrorResponse(Instant.now(), status, error, error, null);
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}