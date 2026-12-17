package com.loriginal.lft.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Flyway must protect remote production while allowing the local development database. */
class ProductionMigrationGuardTest {

    @Test
    void remoteProductionWithoutApprovalIsRefused() {
        assertThatThrownBy(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://db.example.com:5432/lft_db", false, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("production-approved");
    }

    @Test
    void localLoopbackDatabaseIsAllowedWithoutProductionApproval() {
        assertThatCode(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://localhost:5432/lft_db", false, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://127.0.0.1:5432/lft_db", false, false))
                .doesNotThrowAnyException();
    }

    @Test
    void testOnlyMigrationsAreRefusedOnProductionEvenWithApproval() {
        assertThatThrownBy(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://localhost:5432/lft_db", true, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("migration-test");
    }

    @Test
    void approvedRemoteProductionAndTestDatabasesAreAllowed() {
        assertThatCode(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://db.example.com:5432/lft_db", true, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> ProductionMigrationGuard.check("lft_test", false, true))
                .doesNotThrowAnyException();
    }

    @Test
    void unknownOrNonLoopbackConnectionDoesNotBypassProductionApproval() {
        assertThatThrownBy(() -> ProductionMigrationGuard.check("lft_db", null, false, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("production-approved");
        assertThatThrownBy(() -> ProductionMigrationGuard.check(
                "lft_db", "jdbc:postgresql://192.168.1.10:5432/lft_db", false, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("production-approved");
    }
}
