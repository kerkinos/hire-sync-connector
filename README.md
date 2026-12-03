# Hire Sync Connector

A connector that reads a hire ERP (Bramble Hire Manager) over its REST API and turns what it finds into requests for
Trackunit's Rental API. Case study for Software Engineer, Integrations.

## How to run it

You need a Java 21 JDK. Maven is not needed: the wrapper downloads it on first use. On Windows, `mvnw.cmd` takes the
place of `./mvnw`. Run every command from the repository folder.

Build the jar and run the tests:

```
./mvnw verify
```

The demo takes two terminals. In the first, start the stub ERP, a fictional Bramble Hire Manager with a few records.
It serves the files under `stubs/erp` on `http://localhost:8089` until you press Ctrl+C:

```
./mvnw -q test-compile exec:java
```

In the second, run the connector. Sending to Trackunit is not built, so it runs only with `--dry-run`:

```
java -jar target/hire-sync-connector.jar --dry-run
```

The connector reads the ERP and writes each request it would send to Trackunit as one JSON line in `dry-run.jsonl`.
The first run writes one line for each machine. It remembers what it wrote in `sync-state.json`, so a later run writes
only the requests that changed, and `dry-run.jsonl` is empty when nothing did.

To see a change, edit a file in `stubs/erp/__files`, for example give a line in `hires.json` a `returnedDate`, and run
the connector again. The stub serves the new data without a restart, and `dry-run.jsonl` now holds only the request of
that line's machine. Delete `sync-state.json` to start over: the next run writes every request again.

## What I built

## Decisions I made and why

## Assumptions about the vendor I could not verify and my top 5 questions for the vendor's engineers

## What I cut, and why

## Things in the spec that surprised me

## Testing: what I tested and why

## How I used AI

## If I had 2 more days / 2 more weeks

## Time spent
