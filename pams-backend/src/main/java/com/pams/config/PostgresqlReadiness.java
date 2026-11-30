package com.pams.config;

import jakarta.annotation.PostConstruct;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.Properties;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("postgresql")
@RestController
public class PostgresqlReadiness {
    private final JdbcTemplate db;
    private final MigrationVersion minVersion;
    private final MigrationVersion maxVersion;
    private final boolean candidate;

    @Autowired
    public PostgresqlReadiness(JdbcTemplate db, Environment environment,
            @Value("${pams.postgresql.min-schema-version}") String min,
            @Value("${pams.postgresql.max-schema-version}") String max) {
        this(db, environment.matchesProfiles("postgresql-candidate"), min, max);
    }

    private PostgresqlReadiness(JdbcTemplate db, boolean candidate, String min, String max) {
        this.db = db;
        this.candidate = candidate;
        this.minVersion = MigrationVersion.fromVersion(min);
        this.maxVersion = MigrationVersion.fromVersion(max);
        if (minVersion.compareTo(maxVersion) > 0) {
            throw new IllegalArgumentException("Invalid PostgreSQL schema compatibility range");
        }
    }

    public static void run(String[] args) throws SQLException {
        if (args.length != 2 || !args[0].matches("[1-9][0-9]*") || !args[1].matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("Usage: check-postgresql <minimum-schema-version> <maximum-schema-version>");
        }
        String url = System.getenv("PAMS_PG_URL");
        if (url == null || !url.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("PAMS_PG_URL must be a PostgreSQL JDBC URL");
        }
        var properties = new Properties();
        properties.setProperty("user", System.getenv().getOrDefault("PAMS_PG_USER", "pams_runtime"));
        properties.setProperty("password", System.getenv().getOrDefault("PAMS_PG_PASSWORD", ""));
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "10");
        try (var connection = DriverManager.getConnection(url, properties)) {
            connection.setReadOnly(true);
            connection.setSchema("pams");
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            var db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            db.setQueryTimeout(5);
            var actual = new PostgresqlReadiness(db, false, args[0], args[1]).check();
            System.out.println("PostgreSQL release preflight passed at V" + actual);
        }
    }

    @PostConstruct
    void initialize() {
        check();
    }

    @GetMapping("/api/ready")
    public ResponseEntity<String> ready() {
        try {
            check();
            return ResponseEntity.ok("ready");
        } catch (DataAccessException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("not ready");
        }
    }

    private MigrationVersion check() {
        requireRuntimeRole();
        if (candidate) requireReadOnlyRole();
        return requireCompatibleVersion();
    }

    private void requireRuntimeRole() {
        Boolean allowed = db.queryForObject("""
                SELECT current_schema() = 'pams'
                   AND NOT has_database_privilege(current_database(), 'CREATE, TEMP')
                   AND NOT has_schema_privilege('pams', 'CREATE')
                   AND NOT has_schema_privilege('pams_flyway', 'CREATE')
                   AND NOT has_table_privilege('pams_flyway.flyway_schema_history', 'INSERT, UPDATE, DELETE, TRUNCATE')
                   AND has_table_privilege('pams.sys_user', 'INSERT') = ?
                """, Boolean.class, !candidate);
        if (!Boolean.TRUE.equals(allowed)) {
            throw new IllegalStateException("PostgreSQL application requires the configured runtime database role");
        }
    }

    private void requireReadOnlyRole() {
        Boolean readOnly = db.queryForObject("""
                SELECT NOT EXISTS (
                       SELECT 1 FROM pg_class c JOIN pg_namespace n ON c.relnamespace = n.oid
                       WHERE n.nspname IN ('pams', 'pams_flyway')
                       AND CASE
                           WHEN c.relkind = 'S' THEN has_sequence_privilege(c.oid, 'USAGE, UPDATE')
                           WHEN c.relkind IN ('r', 'p', 'v', 'm') THEN
                               NOT has_table_privilege(c.oid, 'SELECT')
                               OR has_table_privilege(c.oid, 'INSERT, UPDATE, DELETE, TRUNCATE, TRIGGER')
                           ELSE false
                       END)
                """, Boolean.class);
        if (!Boolean.TRUE.equals(readOnly)) {
            throw new IllegalStateException("PostgreSQL candidate requires the read-only database role");
        }
    }

    private MigrationVersion requireCompatibleVersion() {
        var versions = db.query("""
                SELECT version, success FROM pams_flyway.flyway_schema_history
                """, (rs, row) -> {
            if (!rs.getBoolean("success")) {
                throw new IllegalStateException("PostgreSQL schema history contains a failed migration");
            }
            String version = rs.getString("version");
            return version == null ? MigrationVersion.EMPTY : MigrationVersion.fromVersion(version);
        });
        MigrationVersion actual = versions.stream().max(Comparator.naturalOrder()).orElse(MigrationVersion.EMPTY);
        if (actual.compareTo(minVersion) < 0 || actual.compareTo(maxVersion) > 0) {
            throw new IllegalStateException("PostgreSQL schema version " + actual + " outside "
                    + minVersion + "–" + maxVersion);
        }
        var modes = db.queryForList("SELECT mode FROM pams_flyway.bootstrap_mode", String.class);
        if (modes.isEmpty()) {
            throw new IllegalStateException("PostgreSQL initialization has not finished");
        }
        if ("historical-import".equals(modes.getFirst())) {
            Boolean admitted = db.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM pams_flyway.historical_import_state
                                   WHERE ? OR opened_at IS NOT NULL)
                    """, Boolean.class, candidate);
            if (!Boolean.TRUE.equals(admitted)) {
                throw new IllegalStateException("PostgreSQL historical import must be reconciled and explicitly opened for writes");
            }
        }
        return actual;
    }
}
