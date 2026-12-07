package com.loriginal.lft.config;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.sql.Connection;
import java.util.Arrays;

/**
 * Refuses to run Flyway against the production database {@code lft_db} unless
 * {@code lft.flyway.production-approved=true} is set explicitly for an approved deployment.
 * Also refuses the test-only location {@code db/migration-test} on {@code lft_db} under any circumstances.
 * Startup fails before any migration runs.
 */
@Configuration
public class ProductionMigrationGuard {

    private static final Logger log = LoggerFactory.getLogger(ProductionMigrationGuard.class);
    static final String PRODUCTION_DB = "lft_db";

    @Bean
    public FlywayMigrationStrategy guardedMigrationStrategy(
            @Value("${lft.flyway.production-approved:false}") boolean productionApproved) {
        return flyway -> {
            String db = databaseName(flyway);
            boolean testLocations = Arrays.stream(flyway.getConfiguration().getLocations())
                    .anyMatch(l -> l.getDescriptor().contains("migration-test"));
            check(db, productionApproved, testLocations);
            log.info("Flyway migrating database '{}' (test locations: {})", db, testLocations);
            flyway.migrate();
        };
    }

    static void check(String db, boolean productionApproved, boolean testLocations) {
        if (PRODUCTION_DB.equalsIgnoreCase(db)) {
            if (testLocations) {
                throw new IllegalStateException("Refusing to apply test-only migrations (db/migration-test) to production database lft_db.");
            }
            if (!productionApproved) {
                throw new IllegalStateException("Refusing to run Flyway against production database lft_db without "
                        + "lft.flyway.production-approved=true (separate approval required).");
            }
        }
    }

    private static String databaseName(Flyway flyway) {
        try (Connection c = flyway.getConfiguration().getDataSource().getConnection()) {
            return c.getCatalog();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot determine the target database before migrating: " + e.getMessage(), e);
        }
    }
}
