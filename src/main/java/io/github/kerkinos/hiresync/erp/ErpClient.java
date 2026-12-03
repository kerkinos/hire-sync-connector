package io.github.kerkinos.hiresync.erp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/** Calls the ERP's API. Its address, user name and password are the erp.* settings in application.properties. */
@Component
public class ErpClient {

    // The most the ERP allows on a page: the fewest requests for a list.
    private static final int PAGE_SIZE = 50;

    private final RestClient restClient;
    private final String username;
    private final String password;

    public ErpClient(RestClient.Builder restClientBuilder,
                     @Value("${erp.base-url}") String baseUrl,
                     @Value("${erp.username}") String username,
                     @Value("${erp.password}") String password) {
        this.restClient = restClientBuilder.baseUrl(baseUrl).build();
        this.username = username;
        this.password = password;
    }

    /**
     * Logs in with the configured user name and password and returns the token.
     * The ERP sends the token as the plain text of the response body, not as JSON, usually with a line break
     * after it. So the body is read as text and the white space around the token is removed.
     */
    public String login() {
        String token = restClient.post()
                .uri("/v3/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", username, "password", password))
                .retrieve()
                .body(String.class);
        return token.strip();
    }

    /** Reads every machine of the hire fleet, page by page, and returns them in the order they arrived. */
    public List<Machine> readMachines(String token) {
        return readAllPages(token, "/v3/machines?fleet=HIRE", Machine.class);
    }

    /**
     * Asks for page 1, 2, 3 ... of the list at the path (which may already carry a query) and returns the items
     * of all pages in the order they arrived. A request that fails is not caught: it ends the read.
     */
    private <T> List<T> readAllPages(String token, String path, Class<T> itemType) {
        // Jackson cannot see T at run time, so it is given the whole type, Page<itemType>.
        ParameterizedTypeReference<Page<T>> pageType = ParameterizedTypeReference.forType(
                ResolvableType.forClassWithGenerics(Page.class, itemType).getType());
        List<T> items = new ArrayList<>();
        int pageNumber = 1;
        while (true) {
            String uri = UriComponentsBuilder.fromUriString(path)
                    .queryParam("page", pageNumber)
                    .queryParam("pageSize", PAGE_SIZE)
                    .toUriString();
            Page<T> page = restClient.get()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(pageType);
            items.addAll(page.items());
            // An empty page ends the read too, so an ERP that never sets lastPage cannot keep it asking for ever.
            if (page.lastPage() || page.items().isEmpty()) {
                return items;
            }
            pageNumber++;
        }
    }
}
