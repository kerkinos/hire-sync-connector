package io.github.kerkinos.hiresync.erp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

/** One machine rented on a hire, for one period. A field the ERP sends as null is null here. */
public record HireLine(
        int lineNo,
        String stockNumber,
        LocalDate startDate,
        LocalTime startTime,
        LocalDate returnedDate,
        LocalTime returnedTime,
        boolean pickupBooked,
        RatePeriod ratePeriod,
        BigDecimal unitPrice) {

    public enum RatePeriod {
        HOUR, DAY, WEEK, MONTH, FIXED
    }
}
