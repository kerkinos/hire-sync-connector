package io.github.kerkinos.hiresync.rental;

/** The customer a contract belongs to. */
public record SyncCustomer(String externalReference, String name, String type) {

    // The name is personal data and must stay out of logs and metrics, so toString shows only the external reference.
    @Override
    public String toString() {
        return "SyncCustomer[externalReference=" + externalReference + "]";
    }
}
