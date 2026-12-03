package io.github.kerkinos.hiresync.erp;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the ERP's API. Its address, user name and password are the erp.* settings in application.properties. */
@Component
public class ErpClient {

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
}
