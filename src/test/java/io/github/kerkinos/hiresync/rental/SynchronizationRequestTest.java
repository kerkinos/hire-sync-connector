package io.github.kerkinos.hiresync.rental;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class SynchronizationRequestTest {

    // A null status makes Trackunit delete the asset, so the connector must refuse it before anything is sent.
    @Test
    void assetWithoutStatusIsRefusedAndTheMessageNamesTheField() {
        assertThatThrownBy(() -> new SyncAsset("SN-1001", "SERIAL_NUMBER", null, List.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("status");
    }
}
