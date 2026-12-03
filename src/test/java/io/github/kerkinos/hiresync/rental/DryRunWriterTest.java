package io.github.kerkinos.hiresync.rental;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

// The mapper is the one Spring supplies to the connector, so the text below is what the connector really writes.
@SpringBootTest
class DryRunWriterTest {

    @Autowired
    JsonMapper jsonMapper;

    @TempDir
    Path folder;

    // People compare this file with what Trackunit would get, so its exact text matters: the leftover of an earlier
    // run is gone, the fields keep their order, and a missing off-rent date and order number are left out.
    @Test
    void writesOneJsonLineForEachRequestAndStartRunReplacesWhatAnEarlierRunLeft() throws IOException {
        Path file = folder.resolve("dry-run.jsonl");
        Files.writeString(file, "a line left by an earlier run\n");
        DryRunWriter writer = new DryRunWriter(jsonMapper, file);

        writer.startRun();
        writer.write(request("SN-1001", "ON_RENT", null, null));
        writer.write(request("SN-2002", "RETURNED", "PO-77", Instant.parse("2026-11-09T17:30:00Z")));

        assertThat(Files.readString(file)).isEqualTo("""
                {"seq":1,"method":"POST","path":"/v1/synchronization",\
                "headers":{"Content-Type":"application/json","X-Update-Strategy":"REPLACE",\
                "X-Validate-Rental-Period":"true","X-Validate-Asset-Exists":"false",\
                "X-Validate-Overlaping-Contract-Items":"false"},\
                "body":{"asset":{"identifier":"SN-1001","identifierType":"SERIAL_NUMBER","status":"ON_RENT",\
                "contractItems":[{"externalReference":"HIRE-5001-1","onRentDate":"2026-11-02T08:00:00Z",\
                "contract":{"externalReference":"HIRE-5001","contractNumber":"5001",\
                "startDate":"2026-11-02T08:00:00Z","status":"OPEN","timeZone":"Europe/London",\
                "customer":{"externalReference":"CUST-7","name":"Acme Builders","type":"CONTRACTOR"}}}]}}}
                {"seq":2,"method":"POST","path":"/v1/synchronization",\
                "headers":{"Content-Type":"application/json","X-Update-Strategy":"REPLACE",\
                "X-Validate-Rental-Period":"true","X-Validate-Asset-Exists":"false",\
                "X-Validate-Overlaping-Contract-Items":"false"},\
                "body":{"asset":{"identifier":"SN-2002","identifierType":"SERIAL_NUMBER","status":"RETURNED",\
                "contractItems":[{"externalReference":"HIRE-5001-1","onRentDate":"2026-11-02T08:00:00Z",\
                "offRentDate":"2026-11-09T17:30:00Z",\
                "contract":{"externalReference":"HIRE-5001","contractNumber":"5001","orderNumber":"PO-77",\
                "startDate":"2026-11-02T08:00:00Z","status":"OPEN","timeZone":"Europe/London",\
                "customer":{"externalReference":"CUST-7","name":"Acme Builders","type":"CONTRACTOR"}}}]}}}
                """);
    }

    private static SynchronizationRequest request(String serialNumber, String assetStatus, String orderNumber,
                                                  Instant offRentDate) {
        SyncCustomer customer = new SyncCustomer("CUST-7", "Acme Builders", "CONTRACTOR");
        SyncContract contract = new SyncContract("HIRE-5001", "5001", orderNumber,
                Instant.parse("2026-11-02T08:00:00Z"), "OPEN", "Europe/London", customer);
        SyncContractItem item = new SyncContractItem("HIRE-5001-1", Instant.parse("2026-11-02T08:00:00Z"),
                offRentDate, contract, null);
        return new SynchronizationRequest(new SyncAsset(serialNumber, "SERIAL_NUMBER", assetStatus, List.of(item)));
    }
}
