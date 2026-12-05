package com.oism.infrastructure.security;

import com.oism.application.order.ChannelCredentialService;
import com.oism.web.error.RestAccessDeniedHandler;
import com.oism.web.error.RestAuthenticationEntryPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/** Bao mat stateless: JWT, phan quyen bang @PreAuthorize, CORS cho frontend Vite (NFR-SEC). */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

        private static final String[] PUBLIC_POST = {
            "/api/v1/auth/register", "/api/v1/auth/login",
            "/api/v1/auth/refresh"
    };
    private static final String[] PUBLIC_DOCS = {
            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/actuator/health", "/ws/**"
    };

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            JwtService jwtService,
                                            ChannelCredentialService channelCredentialService,
                                            RestAuthenticationEntryPoint entryPoint,
                                            RestAccessDeniedHandler deniedHandler,
                                            @Value("${oism.webhook.signature-tolerance-seconds:300}") long signatureToleranceSeconds,
                                            @Value("${oism.webhook.max-body-bytes:1048576}") long webhookMaxBodyBytes) throws Exception {
        WebhookSignatureVerifier signatureVerifier =
                new WebhookSignatureVerifier(Duration.ofSeconds(signatureToleranceSeconds), Clock.systemUTC());
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST).permitAll()
                        .requestMatchers(PUBLIC_DOCS).permitAll()
                        // FR-SIM-01: webhook san chi chap nhan API key cua tenant (X-Api-Key), khong dung JWT
                        .requestMatchers(HttpMethod.POST, WebhookApiKeyFilter.WEBHOOK_PATH_PREFIX + "**").hasRole(WebhookApiKeyFilter.ROLE_WEBHOOK)
                        .anyRequest().authenticated())
                .addFilterBefore(new JwtAuthenticationFilter(jwtService), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new WebhookApiKeyFilter(channelCredentialService, signatureVerifier, webhookMaxBodyBytes),
                        JwtAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${oism.cors.allowed-origins:http://localhost:5173}") String allowedOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(Arrays.stream(allowedOrigins.split(",")).map(String::trim).toList());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", WebhookApiKeyFilter.API_KEY_HEADER,
                WebhookSignatureVerifier.SIGNATURE_HEADER, WebhookSignatureVerifier.TIMESTAMP_HEADER));
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
