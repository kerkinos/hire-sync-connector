package io.github.kerkinos.hiresync.rental;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;

/** The price of a contract item for one interval. The price and the currency are left out of the JSON when null. */
public record SyncRentalRate(
        String interval,
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal unitPrice,
        @JsonInclude(JsonInclude.Include.NON_NULL) String currency) {
}
