package com.pams.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/** Same-origin by default. REST and SockJS share the same explicit cross-origin allowlist. */
@Configuration
public class BrowserOrigins {
    private final List<String> allowed;

    public BrowserOrigins(@Value("${PAMS_CORS_ORIGINS:}") String origins) {
        allowed = Arrays.stream(origins.split(",")).map(String::strip).filter(value -> !value.isEmpty())
                .map(BrowserOrigins::validate).distinct().toList();
    }

    public List<String> allowed() {
        return allowed;
    }

    private static String validate(String value) {
        URI uri = URI.create(value);
        if (uri.getHost() == null || uri.getUserInfo() != null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() > 65535
                || (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("PAMS_CORS_ORIGINS must contain exact HTTP(S) origins without paths");
        }
        return value;
    }

    @Bean
    CorsConfigurationSource apiCors() {
        var configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowed);
        configuration.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    /** Trusted ingress overwrites client-supplied forwarding headers before they reach this filter. */
    @Bean
    FilterRegistrationBean<ForwardedHeaderFilter> forwardedHeaders(
            @Value("${PAMS_TRUST_PROXY_HEADERS:false}") boolean trusted) {
        var handling = new ForwardedHeaderFilter();
        handling.setRemoveOnly(!trusted);
        var filter = new FilterRegistrationBean<>(handling);
        filter.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return filter;
    }
}
