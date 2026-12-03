package io.github.kerkinos.hiresync;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kerkinos.hiresync.erp.ErpClient;
import io.github.kerkinos.hiresync.mapping.RentalRequestMapper;
import io.github.kerkinos.hiresync.rental.DryRunWriter;
import io.github.kerkinos.hiresync.rental.RentalHeaders;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;
import org.wiremock.spring.WireMockConfigurationCustomizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

// The application starts without --dry-run, so its own run does nothing; each test calls SyncRun.run with the option.
// WireMock plays the ERP with the stub files of the demo and puts its own address into the erp.base-url setting.
@SpringBootTest
@EnableWireMock(@ConfigureWireMock(name = "erp", baseUrlProperties = "erp.base-url", filesUnderDirectory = "stubs/erp",
        configurationCustomizers = SyncRunTest.PlainHttp1Only.class))
@ExtendWith(OutputCaptureExtension.class)
class SyncRunTest {

    // The JDK's HTTP client and WireMock clash on HTTP/2 over plain http (see ErpClientTest), so WireMock speaks
    // HTTP/1.1 only.
    static class PlainHttp1Only implements WireMockConfigurationCustomizer {
        @Override
        public void customize(WireMockConfiguration configuration, ConfigureWireMock annotation) {
            configuration.http2PlainDisabled(true);
        }
    }

    private static final Path STUB_FILES = Path.of("stubs/erp/__files");

    @TempDir
    static Path folder;

    @DynamicPropertySource
    static void filesOfTheRun(DynamicPropertyRegistry registry) {
        registry.add("rental.dry-run-file", () -> folder.resolve("dry-run.jsonl").toString());
        registry.add("sync.state-file", () -> folder.resolve("sync-state.json").toString());
    }

    // The status of a machine depends on the moment, so the run gets a clock that stands still.
    @TestBean(methodName = "fixedClock")
    Clock clock;

    static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    }

    @InjectWireMock("erp")
    WireMockServer erp;

    @Autowired
    SyncRun syncRun;

    // The parts of a SyncRun, for the test that builds one with an interval.
    @Autowired
    ErpClient erpClient;

    @Autowired
    RentalRequestMapper mapper;

    @Autowired
    DryRunWriter dryRunWriter;

    @Autowired
    JsonMapper jsonMapper;

    private final Path dryRunFile = folder.resolve("dry-run.jsonl");
    private final Path stateFile = folder.resolve("sync-state.json");

    // Every test starts as a first run: the files of an earlier test are gone.
    @BeforeEach
    void deleteTheFilesOfTheRun() throws IOException {
        Files.deleteIfExists(dryRunFile);
        Files.deleteIfExists(stateFile);
    }

    // A first run must write every machine as Trackunit expects, with no token and no customer name in file or log.
    @Test
    void aFirstRunWritesOneRequestForEachMachineAndKeepsTokenAndCustomerNamesOut(CapturedOutput output)
            throws IOException {
        List<String> stockNumbers = stubValues("machines.json", "stockNumber");

        syncRun.run(new DefaultApplicationArguments("--dry-run"));

        List<JsonNode> lines = requestsInTheDryRunFile();
        assertThat(lines).extracting(line -> line.path("seq").asInt())
                .containsExactlyElementsOf(IntStream.rangeClosed(1, stockNumbers.size()).boxed().toList());
        assertThat(lines).extracting(SyncRunTest::machineOf).containsExactlyInAnyOrderElementsOf(stockNumbers);
        for (JsonNode line : lines) {
            assertThat(line.path("method").asString()).isEqualTo("POST");
            assertThat(line.path("path").asString()).isEqualTo("/v1/synchronization");
            assertThat(line.path("headers")).isEqualTo(jsonMapper.valueToTree(RentalHeaders.EVERY_REQUEST));
        }
        assertThat(Files.readString(dryRunFile)).doesNotContainIgnoringCase("authorization");
        assertThat(output.getAll())
                .contains("requests written: " + stockNumbers.size())
                .doesNotContain(stubValues("accounts.json", "name").toArray(String[]::new));
    }

    // A change in the ERP must reach Trackunit and nothing else may: a run with no change sends no request at all.
    @Test
    void aLaterRunWritesOnlyWhatChangedAndNothingWhenNothingDid() throws IOException {
        syncRun.run(new DefaultApplicationArguments("--dry-run"));

        syncRun.run(new DefaultApplicationArguments("--dry-run"));
        assertThat(Files.readString(dryRunFile)).isEmpty();

        JsonNode hires = jsonMapper.readTree(STUB_FILES.resolve("hires.json"));
        lineOf(hires, "H-1001", "EX-0042").put("returnedDate", "2026-11-20");
        erp.stubFor(get(urlPathEqualTo("/v3/hires")).willReturn(okJson(jsonMapper.writeValueAsString(hires))));
        syncRun.run(new DefaultApplicationArguments("--dry-run"));

        List<JsonNode> lines = requestsInTheDryRunFile();
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).path("seq").asInt()).isEqualTo(1);
        assertThat(machineOf(lines.get(0))).isEqualTo("EX-0042");
    }

    // With REPLACE an empty hire list would remove every machine's rentals in Trackunit, so the run must stop.
    @Test
    void noHiresFromTheErpWritesAndRemembersNothingAndLogsWhy(CapturedOutput output) {
        erp.stubFor(get(urlPathEqualTo("/v3/hires")).willReturn(okJson("""
                {"items": [], "page": 1, "pageSize": 50, "totalItems": 0, "lastPage": true}
                """)));

        // The output so far holds the start-up run's own ERROR line, for it ended without --dry-run.
        int logSoFar = output.getAll().length();

        syncRun.run(new DefaultApplicationArguments("--dry-run"));

        assertThat(dryRunFile).doesNotExist();
        assertThat(stateFile).doesNotExist();
        assertThat(output.getAll().substring(logSoFar).lines().filter(line -> line.contains("ERROR")))
                .singleElement().asString().contains("no hires");
    }

    // A failed run must not stop the next one, and the ERP's answer, which may name a customer, stays out of the log.
    @Test
    void aFailedRunIsLoggedAndTheRunAfterItStillHappens(CapturedOutput output) {
        String customerName = stubValues("accounts.json", "name").get(0);
        erp.stubFor(get(urlPathEqualTo("/v3/accounts"))
                .willReturn(serverError().withBody("Cannot read the account of " + customerName)));
        SyncRun keepsRunning = new SyncRun(erpClient, mapper, dryRunWriter, jsonMapper, stateFile, clock,
                Duration.ofMillis(10));
        ExecutorService thread = Executors.newSingleThreadExecutor();

        try {
            thread.submit(() -> {
                keepsRunning.run(new DefaultApplicationArguments("--dry-run"));
                return null;
            });
            await().atMost(Duration.ofSeconds(10)).untilAsserted(
                    () -> erp.verify(moreThanOrExactly(2), getRequestedFor(urlPathEqualTo("/v3/accounts"))));
        } finally {
            thread.shutdownNow(); // Interrupts the sleep between two runs, which ends the loop.
        }

        // Only the connector's own lines: WireMock logs the body of its stub too.
        List<String> failures = output.getAll().lines().filter(line -> line.contains("The run failed")).toList();
        assertThat(failures).isNotEmpty()
                .allSatisfy(line -> assertThat(line).contains("ERROR").doesNotContain(customerName));
        assertThat(failures.get(0)).contains("InternalServerError");
    }

    // A value of every item in a file of the stub ERP, so the test does not repeat what the stub says.
    private List<String> stubValues(String fileName, String field) {
        return jsonMapper.readTree(STUB_FILES.resolve(fileName)).path("items").valueStream()
                .map(item -> item.path(field).asString())
                .toList();
    }

    private static ObjectNode lineOf(JsonNode hires, String hireNumber, String stockNumber) {
        return hires.path("items").valueStream()
                .filter(hire -> hire.path("hireNumber").asString().equals(hireNumber))
                .flatMap(hire -> hire.path("lines").valueStream())
                .filter(line -> line.path("stockNumber").asString().equals(stockNumber))
                .map(ObjectNode.class::cast)
                .findFirst().orElseThrow();
    }

    private List<JsonNode> requestsInTheDryRunFile() throws IOException {
        return Files.readAllLines(dryRunFile).stream().map(jsonMapper::readTree).toList();
    }

    private static String machineOf(JsonNode line) {
        return line.path("body").path("asset").path("identifier").asString();
    }
}
