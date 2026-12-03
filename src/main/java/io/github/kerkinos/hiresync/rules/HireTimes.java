package io.github.kerkinos.hiresync.rules;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * The ERP sends dates and times as local clock time with no offset. These methods turn them into exact moments.
 * No time of day means the whole day: a start is 00:00:00 and an end is 23:59:59.
 */
public final class HireTimes {

    private HireTimes() {
    }

    public static Instant startOf(LocalDate date, LocalTime time, ZoneId zone) {
        LocalTime start = time != null ? time : LocalTime.MIDNIGHT;
        return date.atTime(start).atZone(zone).toInstant();
    }

    public static Instant endOf(LocalDate date, LocalTime time, ZoneId zone) {
        LocalTime end = time != null ? time : LocalTime.of(23, 59, 59);
        return date.atTime(end).atZone(zone).toInstant();
    }
}
