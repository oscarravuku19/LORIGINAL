package com.loriginal.lft.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Flyway must never touch lft_db without explicit approval, and never apply test-only migrations to it. */
class ProductionMigrationGuardTest {

    @Test
    void productionWithoutApprovalIsRefused() {
        assertThatThrownBy(() -> ProductionMigrationGuard.check("lft_db", false, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("production-approved");
    }

    @Test
    void testOnlyMigrationsAreRefusedOnProductionEvenWithApproval() {
        assertThatThrownBy(() -> ProductionMigrationGuard.check("lft_db", true, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("migration-test");
    }

    @Test
    void approvedProductionAndTestDatabasesAreAllowed() {
        assertThatCode(() -> ProductionMigrationGuard.check("lft_db", true, false)).doesNotThrowAnyException();
        assertThatCode(() -> ProductionMigrationGuard.check("lft_test", false, true)).doesNotThrowAnyException();
    }
}
