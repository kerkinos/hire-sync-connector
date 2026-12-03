# Hire Sync Connector

A connector that reads a hire ERP (Bramble Hire Manager) over its REST API and turns what it finds into requests for
Trackunit's Rental API. Case study for Software Engineer, Integrations.

## How to run it

You need a Java 21 JDK. Maven is not needed: the wrapper downloads it on first use.

```
./mvnw verify
java -jar target/hire-sync-connector.jar
```

The first command builds the jar and runs the tests, the second runs the connector. On Windows, `mvnw.cmd` takes the
place of `./mvnw`.

The stub ERP is a fictional Bramble Hire Manager with a few records. Start it in its own terminal; it serves the files
under `stubs/erp` on `http://localhost:8089` until you press Ctrl+C:

```
./mvnw -q test-compile exec:java
```

Edit a body file in `stubs/erp/__files` and the next request gets the new data, without a restart.

## What I built

## Decisions I made and why

## Assumptions about the vendor I could not verify and my top 5 questions for the vendor's engineers

## What I cut, and why

## Things in the spec that surprised me

## Testing: what I tested and why

## How I used AI

## If I had 2 more days / 2 more weeks

## Time spent
