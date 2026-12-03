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
 * rental.dry-run-file setting. A run calls startRun first, which empties the file, and write only appends, so one run
 * gives one file. The Authorization header is never written, so no token reaches the file.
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

    /** Empties the file and starts the numbering at 1, so a run with nothing to send leaves an empty file. */
    public void startRun() {
        try {
            Files.writeString(file, "");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot empty the dry-run file " + file, e);
        }
        lastSeq = 0;
    }

    public void write(SynchronizationRequest request) {
        int seq = lastSeq + 1;
        String line = jsonMapper.writeValueAsString(
                new Line(seq, "POST", "/v1/synchronization", RentalHeaders.EVERY_REQUEST, request)) + "\n";
        // Always append: startRun emptied the file, so what is in it came from this run.
        try {
            Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the dry-run file " + file, e);
        }
        // Only a request that reached the file counts, so a failed write is tried again with the same seq.
        lastSeq = seq;
    }
}
