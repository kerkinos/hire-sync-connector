package io.github.kerkinos.hiresync.rental;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;

class SentRequestsTest {

    private static final Instant START = Instant.parse("2026-06-01T08:00:00Z");
    private static final String CUSTOMER_NAME = "Example Groundworks Ltd";

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @TempDir
    Path directory;

    // A run that finds nothing new must send nothing, and the memory has to survive from one run to the next.
    @Test
    void aRequestThatWasSentAndSavedIsNotChangedWhenTheFileIsLoadedAgain() {
        var file = directory.resolve("sent-requests.json");
        var request = request("SN-1001", "ON_RENT", contractItem("L-1"));
        var sentRequests = new SentRequests(file, jsonMapper);
        sentRequests.remember(request);
        sentRequests.save();

        assertThat(new SentRequests(file, jsonMapper).hasChanged(request)).isFalse();
    }

    // These are the changes a later run has to push, and a machine that was never sent has nothing to compare with.
    @Test
    void aNewStatusAnExtraContractItemAndAMachineNeverSentAreChanged() {
        var sentRequests = new SentRequests(directory.resolve("sent-requests.json"), jsonMapper);
        sentRequests.remember(request("SN-1001", "ON_RENT", contractItem("L-1")));

        assertThat(sentRequests.hasChanged(request("SN-1001", "AVAILABLE", contractItem("L-1")))).isTrue();
        assertThat(sentRequests.hasChanged(request("SN-1001", "ON_RENT", contractItem("L-1"), contractItem("L-2"))))
                .isTrue();
        assertThat(sentRequests.hasChanged(request("SN-2002", "ON_RENT", contractItem("L-1")))).isTrue();
    }

    // The file must not become a copy of the ERP's data, and a customer name is personal data.
    @Test
    void theFileHoldsTheMachineIdentifierAndAFingerprintAndNotTheCustomerName() throws IOException {
        var file = directory.resolve("sent-requests.json");
        var sentRequests = new SentRequests(file, jsonMapper);
        sentRequests.remember(request("SN-1001", "ON_RENT", contractItem("L-1")));
        sentRequests.save();

        assertThat(Files.readString(file))
                .matches("\\{\"SN-1001\":\"[0-9a-f]{64}\"}")
                .doesNotContain(CUSTOMER_NAME);
    }

    private static SynchronizationRequest request(String identifier, String status, SyncContractItem... contractItems) {
        return new SynchronizationRequest(new SyncAsset(identifier, "SERIAL_NUMBER", status, List.of(contractItems)));
    }

    private static SyncContractItem contractItem(String externalReference) {
        var customer = new SyncCustomer("C-17", CUSTOMER_NAME, "CONTRACTOR");
        var contract = new SyncContract("H-100", "H-100", null, START, "OPEN", null, customer);
        return new SyncContractItem(externalReference, START, null, contract, null);
    }
}
