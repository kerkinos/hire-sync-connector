package io.github.kerkinos.hiresync;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.IntNode;

class StubErpTest {

    // The same stub files as StubErp, on a free port, and on loopback only because WireMock's admin API has no login.
    @RegisterExtension
    static WireMockExtension erp = WireMockExtension.newInstance()
            .options(options().dynamicPort().bindAddress("127.0.0.1").usingFilesUnderDirectory("stubs/erp"))
            .build();

    // A mistake in a stub file would only show when someone starts the demo, so load the files and read every answer.
    @Test
    void stubFilesAnswerLoginAndOnePageOfEachList() throws Exception {
        HttpResponse<String> login = send("POST", "/v3/login");
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.headers().firstValue("Content-Type")).hasValue("text/plain");
        assertThat(login.body()).isEqualTo("stub-token\n");

        for (String path : List.of("/v3/machines", "/v3/hires", "/v3/accounts")) {
            HttpResponse<String> response = send("GET", path);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            JsonNode page = new JsonMapper().readTree(response.body());
            int items = page.path("items").size();
            // The nodes themselves, not asInt() or asBoolean(): those turn 2.5 into 2 and "true" into true.
            assertThat(page.path("items").isArray()).as(path).isTrue();
            assertThat(page.path("page")).as(path).isEqualTo(IntNode.valueOf(1));
            assertThat(page.path("pageSize").isInt()).as(path).isTrue();
            assertThat(page.path("pageSize").intValue()).as(path).isBetween(1, 50).isGreaterThanOrEqualTo(items);
            assertThat(page.path("totalItems")).as(path).isEqualTo(IntNode.valueOf(items));
            assertThat(page.path("lastPage")).as(path).isEqualTo(BooleanNode.TRUE);
        }
    }

    private static HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(erp.url(path)))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
