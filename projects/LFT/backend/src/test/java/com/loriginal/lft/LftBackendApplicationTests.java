package com.loriginal.lft;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Context-load smoke test.
 *
 * Uses the "test" profile which disables Flyway and uses H2 so this test
 * does not require a running PostgreSQL instance.
 */
@SpringBootTest
@ActiveProfiles("test")
class LftBackendApplicationTests {

    @Test
    void contextLoads() {
    }
}
