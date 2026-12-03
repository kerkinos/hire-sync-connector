package io.github.kerkinos.hiresync.rules;

import java.time.Instant;

/** One rental of a machine. end is null while the machine is still out. */
public record RentalPeriod(Instant start, Instant end, boolean pickupBooked) {}
