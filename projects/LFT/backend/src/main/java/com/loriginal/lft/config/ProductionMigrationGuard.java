package com.loriginal.lft.config;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * Requires explicit approval before Flyway can migrate the remote production database
 * {@code lft_db}. A loopback PostgreSQL instance is treated as a local development
 * database. Test-only migration locations are never allowed on {@code lft_db}.
 */
@Configuration
public class ProductionMigrationGuard {

    private static final Logger log = LoggerFactory.getLogger(ProductionMigrationGuard.class);
    static final String PRODUCTION_DB = "lft_db";
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1");

    @Bean
    public FlywayMigrationStrategy guardedMigrationStrategy(
            @Value("${lft.flyway.production-approved:false}") boolean productionApproved) {
        return flyway -> {
            String db = databaseName(flyway);
            String url = flyway.getConfiguration().getUrl();
            boolean testLocations = Arrays.stream(flyway.getConfiguration().getLocations())
                    .anyMatch(l -> l.getDescriptor().contains("migration-test"));
            check(db, url, productionApproved, testLocations);
            log.info("Flyway migrating database '{}' (local connection: {}, test locations: {})",
                    db, isLoopbackPostgresUrl(url), testLocations);
            flyway.migrate();
        };
    }

    static void check(String db, boolean productionApproved, boolean testLocations) {
        check(db, null, productionApproved, testLocations);
    }

    static void check(String db, String jdbcUrl, boolean productionApproved, boolean testLocations) {
        if (PRODUCTION_DB.equalsIgnoreCase(db)) {
            if (testLocations) {
                throw new IllegalStateException("Refusing to apply test-only migrations (db/migration-test) to database lft_db.");
            }
            if (!isLoopbackPostgresUrl(jdbcUrl) && !productionApproved) {
                throw new IllegalStateException("Refusing to run Flyway against remote production database lft_db without "
                        + "lft.flyway.production-approved=true (separate approval required).");
            }
        }
    }

    private static boolean isLoopbackPostgresUrl(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            return false;
        }
        try {
            String host = URI.create(jdbcUrl.substring("jdbc:".length())).getHost();
            return host != null && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return false;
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
