package io.github.kerkinos.hiresync.erp;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/** Calls the ERP's API. Its address, user name and password are the erp.* settings in application.properties. */
@Component
public class ErpClient {

    private static final Logger log = LoggerFactory.getLogger(ErpClient.class);

    // The largest page size the ERP allows.
    private static final int PAGE_SIZE = 50;

    // A request is sent three times at most, the first time included.
    // The JDK HTTP client may itself send a GET once more if a connection closes before any answer; it is not counted.
    private static final int MAX_ATTEMPTS = 3;

    private final RestClient restClient;
    private final String username;
    private final String password;
    private final Duration retryPause;
    private final Duration longestWait;

    public ErpClient(RestClient.Builder restClientBuilder,
                     @Value("${erp.base-url}") String baseUrl,
                     @Value("${erp.username}") String username,
                     @Value("${erp.password}") String password,
                     @Value("${erp.retry-pause}") Duration retryPause,
                     @Value("${erp.longest-wait}") Duration longestWait) {
        this.restClient = restClientBuilder.baseUrl(baseUrl).build();
        this.username = username;
        this.password = password;
        this.retryPause = retryPause;
        this.longestWait = longestWait;
    }

    /**
     * Logs in with the configured user name and password and returns the token.
     * The ERP sends the token as the plain text of the response body, not as JSON, usually with a line break
     * after it. So the body is read as text and the white space around the token is removed.
     */
    public String login() {
        try {
            String token = restClient.post()
                    .uri("/v3/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("username", username, "password", password))
                    .retrieve()
                    .body(String.class);
            return token.strip();
        } catch (HttpClientErrorException.Unauthorized refused) {
            // A wrong user name or password stays wrong, so this is never retried. The error names neither value.
            throw new IllegalStateException("The ERP refused the user name or password");
        }
    }

    /** Reads every machine of the hire fleet, page by page, and returns them in the order they arrived. */
    public List<Machine> readMachines(String token) {
        return readAllPages(token, "/v3/machines?fleet=HIRE", Machine.class, Machine::machineId);
    }

    /**
     * Reads every hire, page by page, and returns them in the order they arrived.
     * The vendor's schema names a single Hire here, but its example is a page like the other lists, so the answer
     * is read as a page.
     */
    public List<Hire> readHires(String token) {
        // Quotations are not contracts; asking only for hires saves requests against the ERP's limit of 60 a minute.
        return readAllPages(token, "/v3/hires?kind=HIRE", Hire.class, Hire::hireId);
    }

    /** Reads every customer account, page by page, and returns them in the order they arrived. */
    public List<Account> readAccounts(String token) {
        return readAllPages(token, "/v3/accounts", Account.class, Account::accountNo);
    }

    /**
     * Asks for page 1, 2, 3 ... of the list at the path (which may already carry a query) and returns the items
     * of all pages in the order they arrived. A failed request is sent again when the vendor documents a way out,
     * such as an expired token or a rate limit (see getPage). Any other failure, or a third failure of one request,
     * throws, so the run stops with an error and nothing is sent: a list with a page missing must never be used,
     * because requests built from it would remove rentals that still exist in the ERP.
     */
    private <T> List<T> readAllPages(String token, String path, Class<T> itemType, Function<T, Object> idOf) {
        // Jackson cannot see T at run time, so it is given the whole type, Page<itemType>.
        ParameterizedTypeReference<Page<T>> pageType = ParameterizedTypeReference.forType(
                ResolvableType.forClassWithGenerics(Page.class, itemType).getType());
        // getPage puts a new token here when the ERP says the old one has expired.
        AtomicReference<String> currentToken = new AtomicReference<>(token);
        List<T> items = new ArrayList<>();
        int pageNumber = 1;
        while (true) {
            Page<T> page = getPage(currentToken, path, pageNumber, pageType);
            items.addAll(page.items());
            // An empty page ends the read too, so an ERP that never sets lastPage cannot keep it asking for ever.
            if (page.lastPage() || page.items().isEmpty()) {
                requireEveryRecord(items, idOf, page.totalItems());
                return items;
            }
            pageNumber++;
        }
    }

    // The items have no order, so a list that changes during the read can repeat a record and miss one.
    private static <T> void requireEveryRecord(List<T> items, Function<T, Object> idOf, int totalItems) {
        long different = items.stream().map(idOf).distinct().count();
        if (different < totalItems) {
            throw new IllegalStateException("The ERP's list changed while it was read: " + different
                    + " different records arrived, but its last page counts " + totalItems + ". Nothing is sent.");
        }
    }

    /** Sends the GET for one page and reacts to the answer as the vendor documents it, three tries at most. */
    private <T> Page<T> getPage(AtomicReference<String> token, String path, int pageNumber,
                                ParameterizedTypeReference<Page<T>> pageType) {
        String uri = UriComponentsBuilder.fromUriString(path)
                .queryParam("page", pageNumber)
                .queryParam("pageSize", PAGE_SIZE)
                .toUriString();
        for (int attempt = 1; ; attempt++) {
            try {
                return restClient.get()
                        .uri(uri)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get())
                        .retrieve()
                        .body(pageType);
            } catch (HttpClientErrorException.Unauthorized expired) {
                if (attempt == MAX_ATTEMPTS) {
                    throw expired;
                }
                warnAboutRetry(path, pageNumber, expired.getStatusCode(), attempt);
                // The caller keeps the old token, so its next list gets one 401 and logs in again: one request.
                token.set(login());
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException.ServiceUnavailable busy) {
                Duration wait = retryAfter(busy);
                // The nightly batch lasts half an hour: the next run is the retry, not this one.
                if (attempt == MAX_ATTEMPTS || wait.compareTo(longestWait) > 0) {
                    throw busy;
                }
                warnAboutRetry(path, pageNumber, busy.getStatusCode(), attempt);
                pause(wait);
            } catch (RestClientException failure) {
                // A network error or time-out; Spring wraps one that strikes while the answer is read in a plain
                // RestClientException. Any other failure, 400 included, is thrown: a wrong request stays wrong.
                if (attempt == MAX_ATTEMPTS || !failure.contains(IOException.class)) {
                    throw failure;
                }
                warnAboutRetry(path, pageNumber, failure.getMostSpecificCause(), attempt);
                pause(retryPause);
            }
        }
    }

    /** The seconds the ERP's Retry-After header asks for, or the configured pause when the header is missing. */
    private Duration retryAfter(HttpStatusCodeException answer) {
        HttpHeaders headers = answer.getResponseHeaders();
        String seconds = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        return seconds == null ? retryPause : Duration.ofSeconds(Long.parseLong(seconds.strip()));
    }

    // Only the path, the page, the status or error and the attempt are logged: no token, no response body.
    private void warnAboutRetry(String path, int pageNumber, Object statusOrError, int attempt) {
        log.warn("Reading {} page {} failed with {} on attempt {} of {}; trying again",
                path, pageNumber, statusOrError, attempt, MAX_ATTEMPTS);
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to ask the ERP again", e);
        }
    }
}
