package io.github.kerkinos.hiresync.rental;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * One machine on one contract, with the time it went on rent and the time it came off rent.
 * While the machine is still on rent, offRentDate is null and is left out of the JSON.
 * A line with no rate period has no rentalRate, which is left out of the JSON too.
 */
public record SyncContractItem(
        String externalReference,
        Instant onRentDate,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant offRentDate,
        SyncContract contract,
        @JsonInclude(JsonInclude.Include.NON_NULL) SyncRentalRate rentalRate) {
}
