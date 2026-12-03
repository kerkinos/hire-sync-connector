package io.github.kerkinos.hiresync.rental;

import java.util.List;
import java.util.Objects;

/**
 * A machine, and the contract items it is on, as Trackunit wants them.
 * Two values must never be null. Trackunit deletes the asset and all its contract items when the status is
 * null. And because requests use REPLACE, the list of contract items decides which rentals Trackunit keeps,
 * so a null list must fail here instead of being sent.
 */
public record SyncAsset(String identifier, String identifierType, String status, List<SyncContractItem> contractItems) {

    public SyncAsset {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(contractItems, "contractItems");
    }
}
