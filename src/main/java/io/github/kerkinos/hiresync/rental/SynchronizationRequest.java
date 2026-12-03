package io.github.kerkinos.hiresync.rental;

/** The body of one POST /v1/synchronization request to Trackunit. It carries one asset, which is one machine. */
public record SynchronizationRequest(SyncAsset asset) {
}
