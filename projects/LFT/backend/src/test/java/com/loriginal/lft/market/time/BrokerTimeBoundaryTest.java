package com.loriginal.lft.market.time;

import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the S4 request-boundary rule around every EU DST transition 2022–2027:
 * for every valid server minute r and every UTC boundary A (minute grid, ±30 h around the change),
 * {@code r >= toServerWallSeconds(A)} holds exactly when {@code toUtc(r) >= A}.
 * So a half-open UTC window [A, B) and the raw window [toServer(A), toServer(B)) select the same bars.
 * Server minutes in the gap or overlap are excluded because {@code toUtc} rejects them.
 */
class BrokerTimeBoundaryTest {

    private final BrokerTimeConverter c = BrokerTimeConverter.metaQuotesDemo();

    @ParameterizedTest
    @ValueSource(strings = {"2022-03-27", "2022-10-30", "2023-03-26", "2023-10-29", "2024-03-31", "2024-10-27",
            "2025-03-30", "2025-10-26", "2026-03-29", "2026-10-25", "2027-03-28", "2027-10-31"})
    void rawWindowEqualsUtcWindowAroundTransition(String sunday) {
        long dayStart = LocalDate.parse(sunday).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        long from = dayStart - 30 * 3600, to = dayStart + 30 * 3600;

        int valid = 0, rejected = 0;
        long[] raws = new long[(int) ((to - from) / 60)];
        long[] utcs = new long[raws.length];
        int n = 0;
        for (long r = from; r < to; r += 60) {
            try {
                utcs[n] = c.toUtc(r).getEpochSecond();
                raws[n++] = r;
                valid++;
            } catch (BrokerTimeException e) {
                rejected++;
            }
        }
        assertThat(rejected).as("gap or overlap minutes").isEqualTo(60);

        int violations = 0;
        for (long a = from - 4 * 3600; a < to + 4 * 3600; a += 60) {
            long serverA = c.toServerWallSeconds(Instant.ofEpochSecond(a));
            for (int i = 0; i < n; i++) {
                if ((raws[i] >= serverA) != (utcs[i] >= a)) violations++;
            }
        }
        assertThat(violations).isZero();
        assertThat(valid).isEqualTo(60 * 60 - 60);
    }
}
