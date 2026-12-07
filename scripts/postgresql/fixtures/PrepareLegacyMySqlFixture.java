import org.flywaydb.core.Flyway;

import java.util.Objects;

/** Prepares only a disposable local MySQL source from the archived migration classes. */
class PrepareLegacyMySqlFixture {
    public static void main(String[] args) {
        String url = System.getenv("PAMS_MYSQL_FIXTURE_URL");
        if (url == null || !url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/concerto_history_fixture(?:_[a-z0-9]+)*(?:\\?[^#]*)?")) {
            throw new IllegalArgumentException("Provide the loopback JDBC URL of a concerto_history_fixture database");
        }
        String user = Objects.requireNonNull(System.getenv("PAMS_MYSQL_FIXTURE_USER"), "PAMS_MYSQL_FIXTURE_USER");
        String password = Objects.toString(System.getenv("PAMS_MYSQL_FIXTURE_PASSWORD"), "");
        var flyway = Flyway.configure().dataSource(url, user, password)
                .locations("classpath:db/migration", "classpath:db/migration-mysql")
                .load();
        flyway.migrate();
        flyway.validate();
        if (!"74".equals(flyway.info().current().getVersion().getVersion())) {
            throw new IllegalStateException("Expected MySQL Flyway V74");
        }
        System.out.println("MySQL fixture schema validated at V74");
    }
}
