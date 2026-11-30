package com.pams;

import com.pams.config.PostgresqlMigration;
import com.pams.config.PostgresqlReadiness;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@SpringBootApplication
@EnableJpaAuditing
public class PartyAffairsManagementSystemApplication {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "migrate-postgresql".equals(args[0])) {
            PostgresqlMigration.run(Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (args.length > 0 && "check-postgresql".equals(args[0])) {
            PostgresqlReadiness.run(Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (args.length > 0 && !args[0].startsWith("--")) {
            throw new IllegalArgumentException("Unknown command: " + args[0]);
        }
        SpringApplication.run(PartyAffairsManagementSystemApplication.class, args);
    }
}
