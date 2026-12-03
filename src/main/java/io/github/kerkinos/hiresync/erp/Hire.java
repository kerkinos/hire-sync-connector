package io.github.kerkinos.hiresync.erp;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * A hire from the ERP, with its customer and its lines.
 * The ERP keeps price quotations in the same list; kind tells a hire from a quotation.
 * The ERP sends more fields than these, and the JSON library ignores the ones the records do not name.
 */
public record Hire(
        long hireId,
        String hireNumber,
        Kind kind,
        State state,
        HireCustomer customer,
        String orderRef,
        LocalDate startDate,
        LocalTime startTime,
        List<HireLine> lines) {

    public enum Kind {
        HIRE, QUOTE
    }

    public enum State {
        UNCONFIRMED, CONFIRMED, CANCELLED, CLOSED
    }
}
