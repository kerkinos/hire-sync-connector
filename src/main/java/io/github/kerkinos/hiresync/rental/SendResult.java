package io.github.kerkinos.hiresync.rental;

/** What the run does after it has sent one request to Trackunit. */
public enum SendResult {

    /** Trackunit has the data. Remember the request, so the next run does not send it again. */
    SENT,

    /**
     * Trackunit did not take this request. Report it and carry on with the next machine.
     * Nothing is remembered, so the next run tries again.
     */
    FAILED,

    /** Every other request would fail too. Stop the run. */
    STOP
}
