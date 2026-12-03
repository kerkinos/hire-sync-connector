package io.github.kerkinos.hiresync.rental;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Sends one request to Trackunit's synchronization endpoint and says what the answer means for the run.
 * A log line names a machine by its identifier and never holds the token, a body or a customer name.
 */
public class RentalClient {

    private static final Logger log = LoggerFactory.getLogger(RentalClient.class);

    // The first send and the sends that repeat it, three in all.
    private static final int MAX_SENDS = 3;

    // The status of an Answer when nothing came back: a network error or a time-out.
    private static final int NO_ANSWER = 0;

    // What came back: the status, the Retry-After header and, for a 400 only, Trackunit's error code.
    private record Answer(int status, String retryAfter, String code) {
    }

    // Trackunit's error answer has more fields; only its code is read.
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ErrorBody(String code) {
    }

    private final RestClient restClient;
    private final String token;
    private final Duration retryPause;

    public RentalClient(RestClient restClient, String token, Duration retryPause) {
        this.restClient = restClient;
        this.token = token;
        this.retryPause = retryPause;
    }

    /** Sends the request, as often as the answers ask for within MAX_SENDS, and returns what to do next. */
    public SendResult send(SynchronizationRequest request) {
        String machine = request.asset().identifier();
        for (int sends = 1; ; sends++) {
            Answer answer = post(request);
            Optional<SendResult> result = meaning(machine, answer);
            if (result.isPresent()) {
                return result.get();
            }
            if (sends == MAX_SENDS) {
                String last = answer.status() == NO_ANSWER ? "no answer" : "status " + answer.status();
                log.error("Trackunit did not take machine {} in {} sends; the last send got {}", machine, sends, last);
                return SendResult.FAILED;
            }
            try {
                Thread.sleep(pauseAfter(answer));
            } catch (InterruptedException e) {
                // The run is being shut down: keep the flag for the caller and stop.
                Thread.currentThread().interrupt();
                log.warn("Interrupted while waiting to send machine {} again, so the run stops", machine);
                return SendResult.STOP;
            }
        }
    }

    /** What the answer means. An empty result means the trouble may pass: send again. */
    private Optional<SendResult> meaning(String machine, Answer answer) {
        int status = answer.status();
        if (status == 200) {
            return Optional.of(SendResult.SENT);
        }
        if (status == 202) {
            log.info("Trackunit stored the data of machine {} but does not know the machine yet", machine);
            return Optional.of(SendResult.SENT);
        }
        if (status == 401) {
            log.error("Trackunit refused the token on machine {}, so every other request would fail too", machine);
            return Optional.of(SendResult.STOP);
        }
        if (status == 400) {
            log.error("Trackunit rejected machine {} with status 400 and code {}; it is not sent again",
                    machine, answer.code());
            return Optional.of(SendResult.FAILED);
        }
        if (status == 403 || status == 404) {
            log.error("Trackunit rejected machine {} with status {}; it is not sent again", machine, status);
            return Optional.of(SendResult.FAILED);
        }
        if (status == NO_ANSWER || status == 409 || status == 429 || status >= 500) {
            return Optional.empty();
        }
        // Any other answer is not in Trackunit's documentation, and sending again would not change it.
        log.error("Trackunit gave an unexpected status {} for machine {}; it is not sent again", status, machine);
        return Optional.of(SendResult.FAILED);
    }

    /** How long to wait before the next send: after a 429 as long as Trackunit asks, else the usual pause. */
    private Duration pauseAfter(Answer answer) {
        if (answer.status() == 429 && answer.retryAfter() != null) {
            try {
                return Duration.ofSeconds(Long.parseLong(answer.retryAfter().strip()));
            } catch (NumberFormatException e) {
                // Retry-After may also hold a date. That is not read, so the usual pause applies.
            }
        }
        return retryPause;
    }

    private Answer post(SynchronizationRequest request) {
        try {
            return restClient.post()
                    .uri("/v1/synchronization")
                    .headers(headers -> RentalHeaders.EVERY_REQUEST.forEach(headers::set))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .body(request)
                    // exchange, not retrieve: an error status is an answer to read here, not an exception.
                    .exchange((httpRequest, response) -> {
                        int status = response.getStatusCode().value();
                        String code = status == 400 ? codeOf(response) : null;
                        return new Answer(status, response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER), code);
                    });
        } catch (ResourceAccessException e) {
            return new Answer(NO_ANSWER, null, null);
        }
    }

    private String codeOf(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            ErrorBody body = response.bodyTo(ErrorBody.class);
            return body == null ? null : body.code();
        } catch (RestClientException e) {
            // A body that is not Trackunit's JSON must not hide the status, so the code is left out.
            return null;
        }
    }
}
