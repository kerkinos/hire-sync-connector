package io.github.kerkinos.hiresync.rental;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes each request the connector would send to Trackunit as one JSON line in the dry-run file, which is the
 * rental.dry-run-file setting. The Authorization header is never written, so no token reaches the file.
 */
@Component
public class DryRunWriter {

    private record Line(int seq, String method, String path, Map<String, String> headers, SynchronizationRequest body) {
    }

    private final JsonMapper jsonMapper;
    private final Path file;
    private int lastSeq;

    public DryRunWriter(JsonMapper jsonMapper, @Value("${rental.dry-run-file}") Path file) {
        this.jsonMapper = jsonMapper;
        this.file = file;
    }

    public void write(SynchronizationRequest request) {
        int seq = lastSeq + 1;
        String line = jsonMapper.writeValueAsString(
                new Line(seq, "POST", "/v1/synchronization", RentalHeaders.EVERY_REQUEST, request)) + "\n";
        // The first write of a run replaces a file an earlier run left, so one run gives one file.
        StandardOpenOption mode = seq == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND;
        try {
            Files.writeString(file, line, StandardOpenOption.CREATE, mode);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the dry-run file " + file, e);
        }
        // Only a request that reached the file counts, so a failed write is tried again with the same seq.
        lastSeq = seq;
    }
}
