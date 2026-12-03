package io.github.kerkinos.hiresync.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class HireTimesTest {

    private static final ZoneId LONDON = ZoneId.of("Europe/London");

    // In summer London is one hour ahead of UTC, so the ERP's 08:00 is 07:00 UTC.
    @Test
    void summerTimeIsOneHourAheadOfUtc() {
        Instant start = HireTimes.startOf(LocalDate.of(2026, 7, 1), LocalTime.of(8, 0), LONDON);

        assertThat(start).isEqualTo(Instant.parse("2026-07-01T07:00:00Z"));
    }

    // In winter London time equals UTC, so a fixed one-hour offset would be wrong.
    @Test
    void winterTimeEqualsUtc() {
        Instant start = HireTimes.startOf(LocalDate.of(2026, 1, 15), LocalTime.of(8, 0), LONDON);

        assertThat(start).isEqualTo(Instant.parse("2026-01-15T08:00:00Z"));
    }

    // No time of day means the whole day, so a start is local midnight: 23:00 UTC the evening before in summer.
    @Test
    void startWithoutTimeIsMidnightLocalTime() {
        Instant start = HireTimes.startOf(LocalDate.of(2026, 7, 1), null, LONDON);

        assertThat(start).isEqualTo(Instant.parse("2026-06-30T23:00:00Z"));
    }

    // No time of day means the whole day, so an end is 23:59:59 local time: 22:59:59 UTC in summer.
    @Test
    void endWithoutTimeIsOneSecondBeforeMidnightLocalTime() {
        Instant end = HireTimes.endOf(LocalDate.of(2026, 7, 1), null, LONDON);

        assertThat(end).isEqualTo(Instant.parse("2026-07-01T22:59:59Z"));
    }
}
