package com.pams.config;

import com.pams.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.core.annotation.Order;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.cors.CorsConfigurationSource;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration cfg) throws Exception {
        return cfg.getAuthenticationManager();
    }

    /** WebSocket 路径完全跳过 Spring Security 过滤链 */
    @Bean
    @Order(0)
    public SecurityFilterChain wsFilterChain(HttpSecurity http) throws Exception {
        http.securityMatchers(m -> m.requestMatchers("/ws", "/ws/**"))
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .csrf(c -> c.disable())
            .cors(c -> c.disable());
        return http.build();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
                                           @Qualifier("apiCors") CorsConfigurationSource apiCors) throws Exception {
        http.csrf(c -> c.disable())
            .cors(c -> c.configurationSource(apiCors))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll()
                // The dedicated worker connector authenticates this path before the security chain.
                .requestMatchers("/internal/agent-python/**").permitAll()
                .requestMatchers("/api/auth/login", "/api/auth/logout", "/api/ping", "/api/ready").permitAll()
                // 组织注册：免登录（新组织尚无账号），限流在 OrgService 内做
                .requestMatchers(HttpMethod.POST, "/api/orgs/register").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/account-setup").permitAll()
                // 组织公开列表：免登录（登录页组织选择/品牌用，仅非敏感字段）
                .requestMatchers(HttpMethod.GET, "/api/orgs/public").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/signins/scan").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/signins/scan-config").permitAll()
                // 静态文件目录不再匿名直出（2026-08 审计 M4）：<img>/<a> 直链由登录时下发的
                // pams_token Cookie 兜底鉴权（见 JwtAuthenticationFilter），其余一律走 /api/files/{id}/download
                .requestMatchers(HttpMethod.GET, "/uploads/**").authenticated()
                .anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> {
                res.setStatus(401);
                res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("{\"code\":401,\"message\":\"未登录或登录已过期\",\"data\":null}");
            }))
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
