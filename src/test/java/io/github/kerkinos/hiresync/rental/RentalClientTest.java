package io.github.kerkinos.hiresync.rental;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.status;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

// No Spring context: WireMock plays Trackunit. The RestClient sits on the JDK's HTTP client, which repeats nothing
// by itself, so every request WireMock sees was sent by RentalClient.
class RentalClientTest {

    private static final String PATH = "/v1/synchronization";
    private static final String TOKEN = "token-1234";

    // WireMock stays on HTTP/1.1: the JDK client's try at HTTP/2 over plain http makes a POST fail (EOFException).
    @RegisterExtension
    static WireMockExtension trackunit = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
            .build();

    private RentalClient client;

    @BeforeEach
    void createClient() {
        RestClient restClient = RestClient.builder()
                .baseUrl(trackunit.baseUrl())
                .requestFactory(new JdkClientHttpRequestFactory())
                .build();
        client = new RentalClient(restClient, TOKEN, Duration.ZERO);
    }

    // Trackunit acts on these headers (REPLACE, the validations) and on the token, so each must reach it with the JSON.
    @Test
    void sendsTheRequestAsJsonWithTheFixedHeadersAndTheBearerToken() {
        trackunit.stubFor(post(PATH).willReturn(ok()));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.SENT);
        RequestPatternBuilder expected = postRequestedFor(urlEqualTo(PATH))
                .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                .withRequestBody(equalToJson("""
                        {"asset": {"identifier": "EX-0042", "identifierType": "EXTERNAL_REFERENCE", "status": "ON_RENT",
                         "contractItems": [{"externalReference": "HIRE-5001-1", "onRentDate": "2026-11-02T08:00:00Z",
                          "contract": {"externalReference": "HIRE-5001", "startDate": "2026-11-02T08:00:00Z",
                           "status": "OPEN", "customer": {"externalReference": "CUST-7", "name": "Acme Builders",
                            "type": "CONTRACTOR"}}}]}}
                        """));
        RentalHeaders.EVERY_REQUEST.forEach((name, value) -> expected.withHeader(name, equalTo(value)));
        trackunit.verify(exactly(1), expected);
    }

    // A 202 is a success: Trackunit keeps the data until it knows the machine, so a failure would resend it every run.
    @Test
    void anAnswer202IsSentToo() {
        trackunit.stubFor(post(PATH).willReturn(status(202)));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.SENT);
        trackunit.verify(exactly(1), postRequestedFor(urlEqualTo(PATH)));
    }

    // The same request would get the same 400, so a second try cannot help and only delays the machines after it.
    @Test
    void anAnswer400FailsTheMachineAfterOneRequest() {
        trackunit.stubFor(post(PATH).willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"status\": 400, \"code\": \"invalid_rental_period\", \"message\": \"Too early\"}")));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.FAILED);
        trackunit.verify(exactly(1), postRequestedFor(urlEqualTo(PATH)));
    }

    // A wrong token fails every request, so the run must stop at the first one instead of failing all the machines.
    @Test
    void anAnswer401StopsTheRunAfterOneRequest() {
        trackunit.stubFor(post(PATH).willReturn(status(401)));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.STOP);
        trackunit.verify(exactly(1), postRequestedFor(urlEqualTo(PATH)));
    }

    // A server that is only briefly down must not cost the machine its update.
    @Test
    void anAnswer503IsSentAgainAndTheNextAnswerCounts() {
        trackunit.stubFor(post(PATH).inScenario("outage").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(status(503)).willSetStateTo("up again"));
        trackunit.stubFor(post(PATH).inScenario("outage").whenScenarioStateIs("up again")
                .willReturn(ok()));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.SENT);
        trackunit.verify(exactly(2), postRequestedFor(urlEqualTo(PATH)));
    }

    // A server that stays down must not keep the run waiting for ever: three sends, then the machine is reported.
    @Test
    void threeAnswers503FailTheMachineAfterThreeRequests() {
        trackunit.stubFor(post(PATH).willReturn(status(503)));

        SendResult result = client.send(request());

        assertThat(result).isEqualTo(SendResult.FAILED);
        trackunit.verify(exactly(3), postRequestedFor(urlEqualTo(PATH)));
    }

    private static SynchronizationRequest request() {
        SyncCustomer customer = new SyncCustomer("CUST-7", "Acme Builders", "CONTRACTOR");
        SyncContract contract = new SyncContract("HIRE-5001", null, null,
                Instant.parse("2026-11-02T08:00:00Z"), "OPEN", null, customer);
        SyncContractItem item = new SyncContractItem("HIRE-5001-1", Instant.parse("2026-11-02T08:00:00Z"),
                null, contract, null);
        return new SynchronizationRequest(new SyncAsset("EX-0042", "EXTERNAL_REFERENCE", "ON_RENT", List.of(item)));
    }
}
