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

/** Protects remote production migrations while allowing the local development database. */
@Configuration
public class ProductionMigrationGuard {

    private static final Logger log = LoggerFactory.getLogger(ProductionMigrationGuard.class);
    static final String PRODUCTION_DB = "lft_db";
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1");

    @Bean
    public FlywayMigrationStrategy guardedMigrationStrategy(
            @Value("${lft.flyway.production-approved:false}") boolean productionApproved) {
        return flyway -> {
            TargetDatabase target = targetDatabase(flyway);
            boolean testLocations = Arrays.stream(flyway.getConfiguration().getLocations())
                    .anyMatch(l -> l.getDescriptor().contains("migration-test"));
            check(target.name(), target.url(), productionApproved, testLocations);
            log.info("Flyway migrating database '{}' (local connection: {}, test locations: {})",
                    target.name(), isLoopbackPostgresUrl(target.url()), testLocations);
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

    private static TargetDatabase targetDatabase(Flyway flyway) {
        try (Connection c = flyway.getConfiguration().getDataSource().getConnection()) {
            // Spring Boot supplies Flyway with the configured DataSource; obtain its URL
            // from JDBC metadata because Flyway's own URL may be unset.
            return new TargetDatabase(c.getCatalog(), c.getMetaData().getURL());
        } catch (Exception e) {
            throw new IllegalStateException("Cannot determine the target database before migrating: " + e.getMessage(), e);
        }
    }

    private record TargetDatabase(String name, String url) { }
}
