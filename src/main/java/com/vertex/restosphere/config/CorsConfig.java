package com.vertex.restosphere.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
public class CorsConfig {

    // Mac dinh cho Vite (5173) va Expo web (8081); doi bang CORS_ALLOWED_ORIGINS khi deploy.
    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins}") List<String> origins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // React Native always sends an Origin with a WebSocket and it does not match behind a
        // tunnel.
        // Any origin is safe here: the token travels in the CONNECT frame, never in a cookie.
        CorsConfiguration realtime = new CorsConfiguration();
        realtime.setAllowedOriginPatterns(List.of("*"));
        source.registerCorsConfiguration(RealtimeConfig.ENDPOINT, realtime);
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
