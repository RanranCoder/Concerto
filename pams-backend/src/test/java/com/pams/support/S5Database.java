package com.pams.support;

import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Restricts synthetic writes to named PostgreSQL acceptance databases on loopback. */
public final class S5Database {
    private S5Database() {}

    public static String requireUrl(String url) {
        return requireUrl(url, "pams_s5_[A-Za-z0-9_]+");
    }

    public static String requireBatchSixUrl(String url) {
        return requireUrl(url, "pams_s5_batch6_[a-f0-9]{12}");
    }

    private static String requireUrl(String url, String databasePattern) {
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/"
                + databasePattern + "(?:\\?[^#]*)?")) {
            throw new IllegalStateException("S5 requires an isolated PostgreSQL acceptance database on loopback");
        }
        return url;
    }

    public static void register(DynamicPropertyRegistry registry, String url) {
        registry.add("spring.datasource.url", () -> requireUrl(url));
        registry.add("spring.datasource.username", () -> credentials("PAMS_S5_DB_USER"));
        registry.add("spring.datasource.password", () -> credentials("PAMS_S5_DB_PASSWORD"));
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO pams");
        registry.add("spring.datasource.hikari.data-source-properties.stringtype", () -> "unspecified");
        registry.add("spring.flyway.enabled", () -> false);
    }

    public static void configureChild(Map<String, String> env, String url) {
        String jdbcUrl = requireUrl(url) + (url.contains("?") ? "&" : "?")
                + "currentSchema=pams&stringtype=unspecified";
        env.put("SPRING_DATASOURCE_URL", jdbcUrl);
        env.put("SPRING_DATASOURCE_USERNAME", credentials("PAMS_S5_DB_USER"));
        env.put("SPRING_DATASOURCE_PASSWORD", credentials("PAMS_S5_DB_PASSWORD"));
        env.put("SPRING_DATASOURCE_DRIVER_CLASS_NAME", "org.postgresql.Driver");
        env.put("SPRING_FLYWAY_ENABLED", "false");
    }

    private static String credentials(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing database credential " + name);
        }
        return value;
    }
}
