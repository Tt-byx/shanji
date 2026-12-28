package com.shanji.server.config;

import com.shanji.server.auth.JwtAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final org.springframework.core.env.Environment environment;
    private final JwtAuthFilter jwtAuthFilter;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    @Value("${shanji.ai.require-login:false}")
    private boolean aiRequiresLogin;

    @Value("${shanji.cors-origins:}")
    private String allowedOrigins;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(errors -> errors.authenticationEntryPoint((req, resp, ex) -> {
                resp.setStatus(401);
                resp.setHeader("WWW-Authenticate", "Bearer");
                resp.setContentType("application/json;charset=UTF-8");
                json.writeValue(resp.getOutputStream(), com.shanji.server.common.ApiResponse.error(401, "请先登录或重新登录"));
            }).accessDeniedHandler((req, resp, ex) -> {
                resp.setStatus(403);
                resp.setContentType("application/json;charset=UTF-8");
                json.writeValue(resp.getOutputStream(), com.shanji.server.common.ApiResponse.error(403, "当前服务未开放此功能"));
            }))
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers(HttpMethod.GET, "/api/health").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll();
                if (environment.matchesProfiles("public")) {
                    // A public AI account never grants ledger sync, MCP or private tool access.
                    auth.requestMatchers(HttpMethod.GET, "/api/ai/quota", "/api/ai/chat/stream/*").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/auth/delete", "/api/ai/feedback",
                            "/api/ai/parse", "/api/ai/vision", "/api/ai/chat", "/api/ai/chat/task",
                            "/api/ai/insight", "/api/ai/subscribe-scan", "/api/ai/duplicate-scan",
                            "/api/ai/classify-batch", "/api/ai/search-plan").authenticated()
                        .anyRequest().denyAll();
                } else {
                    // Only personal deployments expose MCP with separately revocable tokens.
                    auth.requestMatchers("/mcp").permitAll();
                    if (!aiRequiresLogin) auth.requestMatchers("/api/ai/**").permitAll();
                    auth.anyRequest().authenticated();
                }
            })
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        // Native clients do not send Origin. Only explicitly configured web frontends get CORS.
        cfg.setAllowedOrigins(java.util.Arrays.stream(allowedOrigins.split(",")).map(String::trim)
            .filter(s -> !s.isEmpty() && !s.contains("*") && s.startsWith("https://")).toList());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key", "Mcp-Session-Id", "MCP-Protocol-Version"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        source.registerCorsConfiguration("/mcp", cfg);
        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
