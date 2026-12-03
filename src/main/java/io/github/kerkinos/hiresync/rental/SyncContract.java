package io.github.kerkinos.hiresync.rental;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * A hire contract and the customer it belongs to.
 * The contract number, the order number and the time zone are optional: when one is null it is left out of the JSON.
 */
public record SyncContract(
        String externalReference,
        @JsonInclude(JsonInclude.Include.NON_NULL) String contractNumber,
        @JsonInclude(JsonInclude.Include.NON_NULL) String orderNumber,
        Instant startDate,
        String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) String timeZone,
        SyncCustomer customer) {
}
