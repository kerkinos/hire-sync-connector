package io.github.kerkinos.hiresync.rental;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Remembers a fingerprint of the last request sent for each machine, so a run sends only what changed.
 * A fingerprint and not the request: the request holds customer names, and a copy of the ERP's data would go stale.
 */
public class SentRequests {

    private final Path file;
    private final JsonMapper jsonMapper;
    private final Map<String, String> fingerprints;

    public SentRequests(Path file, JsonMapper jsonMapper) {
        this.file = file;
        this.jsonMapper = jsonMapper;
        this.fingerprints = Files.exists(file)
                ? jsonMapper.readValue(file, new TypeReference<HashMap<String, String>>() { })
                : new HashMap<>();
    }

    public boolean hasChanged(SynchronizationRequest request) {
        // A machine never sent has no entry, and null equals no fingerprint.
        return !fingerprint(request).equals(fingerprints.get(request.asset().identifier()));
    }

    public void remember(SynchronizationRequest request) {
        fingerprints.put(request.asset().identifier(), fingerprint(request));
    }

    public void save() {
        // Written beside the file and then moved into place, so a run that dies here cannot leave half a file
        // that stops every later run.
        Path temporaryFile = file.resolveSibling(file.getFileName() + ".tmp");
        jsonMapper.writeValue(temporaryFile, fingerprints);
        try {
            Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save the state file " + file, e);
        }
    }

    private String fingerprint(SynchronizationRequest request) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(jsonMapper.writeValueAsBytes(request));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }
}
