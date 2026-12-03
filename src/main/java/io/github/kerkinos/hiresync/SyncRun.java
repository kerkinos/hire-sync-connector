package io.github.kerkinos.hiresync;

import io.github.kerkinos.hiresync.erp.Account;
import io.github.kerkinos.hiresync.erp.ErpClient;
import io.github.kerkinos.hiresync.erp.Hire;
import io.github.kerkinos.hiresync.erp.Machine;
import io.github.kerkinos.hiresync.mapping.RentalRequestMapper;
import io.github.kerkinos.hiresync.rental.DryRunWriter;
import io.github.kerkinos.hiresync.rental.SentRequests;
import io.github.kerkinos.hiresync.rental.SynchronizationRequest;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the connector: each run reads the ERP, builds the Rental API requests and writes those that changed since the
 * last run to the dry-run file. Sending to Trackunit is not built, so it runs only with the option --dry-run.
 * With the setting sync.interval empty there is one run, and a failed read is not caught: the program ends with the
 * exception, and nothing is written or remembered. With a value, the program runs again after each interval and
 * logs a failed run instead of ending.
 */
@Component
public class SyncRun implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SyncRun.class);

    private final ErpClient erpClient;
    private final RentalRequestMapper mapper;
    private final DryRunWriter dryRunWriter;
    private final JsonMapper jsonMapper;
    private final Path stateFile;
    private final Clock clock;
    // Null when sync.interval is empty: then there is one run.
    private final Duration interval;

    public SyncRun(ErpClient erpClient, RentalRequestMapper mapper, DryRunWriter dryRunWriter, JsonMapper jsonMapper,
                   @Value("${sync.state-file}") Path stateFile, Clock clock,
                   @Value("${sync.interval}") Duration interval) {
        this.erpClient = erpClient;
        this.mapper = mapper;
        this.dryRunWriter = dryRunWriter;
        this.jsonMapper = jsonMapper;
        this.stateFile = stateFile;
        this.clock = clock;
        this.interval = interval;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!arguments.containsOption("dry-run")) {
            log.error("Sending to Trackunit is not built, so nothing was read. Run the connector with --dry-run.");
            return;
        }
        if (interval == null) {
            syncOnce();
        } else {
            keepRunning();
        }
    }

    private void keepRunning() {
        try {
            while (true) {
                try {
                    syncOnce();
                } catch (RuntimeException failure) {
                    // Only the type: an ERP error's message holds the body of the answer, which may name a customer.
                    log.error("The run failed, the next run is in {}: {}", interval, failure.getClass().getName());
                }
                // One thread, and the sleep follows the end of a run: two runs can never overlap.
                Thread.sleep(interval);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private void syncOnce() {
        log.info("Run started");
        String token = erpClient.login();
        List<Machine> machines = erpClient.readMachines(token);
        List<Hire> hires = erpClient.readHires(token);
        List<Account> accounts = erpClient.readAccounts(token);

        if (hires.isEmpty()) {
            log.error("The ERP returned no hires, so nothing is written: requests use REPLACE, "
                    + "and empty requests would remove every machine's rentals.");
            return;
        }

        List<SynchronizationRequest> requests = mapper.toRequests(machines, hires, accounts, clock.instant());

        // Created for each run, so it reads the file as the last run left it.
        SentRequests sentRequests = new SentRequests(stateFile, jsonMapper);
        dryRunWriter.startRun();
        int written = 0;
        for (SynchronizationRequest request : requests) {
            if (sentRequests.hasChanged(request)) {
                dryRunWriter.write(request);
                sentRequests.remember(request);
                written++;
            }
        }
        sentRequests.save();

        int heldBack = machines.size() - requests.size();
        log.info("Machines read: {}, requests built: {}, requests written: {}, requests unchanged: {}{}",
                machines.size(), requests.size(), written, requests.size() - written,
                heldBack > 0 ? ", machines held back: " + heldBack + " (the warnings above name them)" : "");
    }
}
