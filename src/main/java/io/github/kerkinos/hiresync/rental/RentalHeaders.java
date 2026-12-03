package io.github.kerkinos.hiresync.rental;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The headers every request to Trackunit's synchronization endpoint carries, in the order they are written.
 * The Authorization header is not here: it holds a secret, so it is added only when a request is really sent.
 */
public final class RentalHeaders {

    public static final Map<String, String> EVERY_REQUEST = everyRequest();

    private RentalHeaders() {
    }

    private static Map<String, String> everyRequest() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Update-Strategy", "REPLACE");
        headers.put("X-Validate-Rental-Period", "true");
        headers.put("X-Validate-Asset-Exists", "false");
        // "Overlaping" is spelled as in Trackunit's spec.
        headers.put("X-Validate-Overlaping-Contract-Items", "false");
        return Collections.unmodifiableMap(headers);
    }
}
