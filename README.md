# Hire Sync Connector

Reads a hire company's ERP (Bramble Hire Manager) and builds the requests that tell Trackunit which customer rents
which machine and when. Case study for Software Engineer, Integrations.

## How to run it

You need a Java 21 JDK. Run every command from the repository folder. On Windows use `mvnw.cmd` in place of `./mvnw`.

1. Build it and run the tests.
   ```
   ./mvnw verify
   ```
2. Start the stub ERP in its own terminal. It is a fake ERP with invented data.
   ```
   ./mvnw -q test-compile exec:java
   ```
3. Run the connector in a second terminal.
   ```
   java -jar target/hire-sync-connector.jar --dry-run
   ```
4. Open `dry-run.jsonl`. It has one line for each request Trackunit would get. There are six, one per machine.
5. Run it again. The file is empty because nothing changed.
6. Open `stubs/erp/__files/hires.json` and set `returnedDate` on the line of hire H-1001. Run again. Only machine
   EX-0042 is written.
7. Delete `sync-state.json` to start over.

The folder `samples` holds the files from steps 4 and 6. `stubs/erp/README.md` says what each stub record shows. A real
installation sets `ERP_BASE_URL`, `ERP_USERNAME` and `ERP_PASSWORD`. That way no real password is committed.

## What I built

One run does three things.

1. It logs in to the ERP and reads the machines, the hires and the customer accounts, page by page.
2. It builds one request per machine with the machine's status and all its rentals.
3. It writes the requests that changed since the last run to `dry-run.jsonl`.

One part is not finished. `RentalClient` sends a request to Trackunit and decides what each answer means. It is built
and tested but the run does not use it. The connector works only with `--dry-run`.

## Decisions I made and why

**What counts as an asset and a contract**

- An asset is a machine of the hire fleet. Machines for sale are left out. I identify a machine by its stock number
  because the spec says serial numbers are "not always filled in".
- A contract is a hire that is confirmed or closed. Quotations, unconfirmed hires and cancelled hires are not rentals.
- Each line of a hire is one rental. It ends only when the line has a returned date. The due-back date is only a plan.
- I use the update strategy REPLACE. Each request then holds everything about one machine. A hire that was deleted in
  the ERP is also removed from Trackunit. With the other strategy, APPEND, it would stay there for ever.
- REPLACE has a price. A request that leaves out one rental removes that rental in Trackunit. When one record of a
  machine cannot be sent, nothing is sent for that machine and the log says why. Trackunit keeps what it has. The cases
  are an unknown account, a missing field and two customers on one machine at the same time.

**Status rule**

The status is the first of these that fits.

1. `PICK_UP_READY` when the machine is out now and the collection is booked for every rental that is out.
2. `ON_RENT` when the machine is out now.
3. `RESERVED` when it is not out but a rental starts later.
4. `IN_REPAIR` when it is in the workshop.
5. `AVAILABLE` in every other case.

A machine can be on several hires and every one of them counts. No status is stored. Each run works it out again from
the hires and the current time.

**Time zones**

- The ERP sends London clock time. I convert it to UTC and Java takes care of summer and winter time. The zone is a
  setting.
- A date with no time of day means the whole day.
- Twice a year the clocks change. One hour then does not exist or exists twice. I wrote no rule for that hour. Java
  moves a time that does not exist one hour forward and takes the first of a time that exists twice.

**Incremental strategy**

- Each run reads everything and writes only what changed. To know what changed I keep one fingerprint (SHA-256) of the
  last request per machine. I keep no ERP data.
- The ERP can list only the hires that changed since a given moment. I do not use that. It looks at the hire's main
  record. A hire's lines are saved separately. When a machine is returned only its line changes and the hire is
  not listed. A deleted hire is not listed either.

**Failure handling**

- The ERP's token expires after five minutes. The connector then logs in again.
- When the ERP answers 429 or 503 the connector waits as long as the ERP asks. After a network error it waits two
  seconds. It tries a request three times at most.
- A wait of more than a minute fails the run. The ERP decides that number and a wrong value would freeze the
  connector. After a long wait the pages already read are also out of date.
- A read with records missing stops the run and nothing is written. The same happens when the ERP returns no hires at
  all.
- `RentalClient` decides what Trackunit's answers mean. 400, 403 and 404 fail that machine only. 409, 429 and 5xx are
  sent again. 401 stops the run.
- No customer name reaches the log. E-mail addresses and phone numbers are never read.

**How it runs**

- By default it does one run and exits. A scheduler can start it. With `--sync.interval=15m` it keeps running and
  waits 15 minutes after each run. Two runs never overlap.
- I suggest every 15 minutes. A full read takes about a minute and rentals change by the hour.
- When the ERP cannot be reached the run stops with an error and writes nothing. The next run reads everything again.
- The metrics I would expose are the time of the last successful run, the number of records skipped or held back and
  the duration of a run. I would alert when there was no successful run for an hour.
- The libraries I added are `spring-boot-starter-restclient` for HTTP and JSON, `spring-boot-starter-test` for JUnit
  and AssertJ, `wiremock-spring-boot` for a fake ERP and a fake Trackunit and `exec-maven-plugin` to start the stub
  with one command.

## Assumptions about the vendor I could not verify and my top 5 questions for the vendor's engineers

**Assumptions**

- The hires list is a page. Its schema names one hire but its example is a page.
- "Collection booked" means PICK_UP_READY and a trade account is a CONTRACTOR. Both are my interpretation.
- Unconfirmed hires are left out.
- Line numbers are not used again. My reference for a rental is the hire id and the line number.

**Questions**

1. The spec says times are "not adjusted for daylight saving". Is that London clock time or winter time all year? In
   summer the two differ by one hour. Every start and end would then be wrong by that hour.
2. Does saving a hire line change the hire's `modifiedAt`? The "changed since" list uses that field. If a line can
   change without it, that list can never show a returned machine.
3. Can the API tell me which hires were deleted? Today a deleted hire is only missing from the list. I cannot tell
   that apart from a hire my read missed.
4. The spec says the order of a list is not specified. Can you give a fixed order, a snapshot or a cursor? Without one
   a list can change while I read it and a record can be missed.
5. The spec says a line's stock number is free text in older hires. From which version does it always match the
   machine register? I find a line's machine by this field and a line that does not match is skipped.

## What I cut, and why

- Sending to Trackunit from the run. `RentalClient` can send one request but the run never uses it. I ran out of time.
  It is the first thing I would do next.
- Telling Trackunit that a machine left the hire fleet. Today nothing is sent for it any more and its old rentals stay
  in Trackunit.
- A clean failure. A single run that fails prints Java's error report and that can include the ERP's error text. Two
  error cases also end with exit code 0. They are a start without `--dry-run` and an ERP that returns no hires.
- Addresses and contact details in the request. Trackunit does not require them.
- The stub has no case of two customers on one machine. The tests cover it.

## Things in the spec that surprised me

- The ERP can list the hires that changed since a given moment. It only notices a change to the hire's main record.
  The lines are saved separately. A returned machine changes only a line and that list does not show it.
- The hires list has the schema of one hire and the example of a page.
- The spec says a line's stock number is free text in older hires.
- The lists have no fixed order and no snapshot. A list can change while it is read.
- A null status makes Trackunit delete the asset's rental data.

## Testing: what I tested and why

There are 57 tests. They are on the rules where a mistake takes a renter's access away or shows one renter another's
data.

- The status rule, the time conversion and the mapper with every case that holds a machine back.
- The ERP client and the sender against WireMock. They cover paging, each failure and each answer.
- A whole run on the stub's data. Only changes are written and no customer name reaches the log.

I did not test the nights when the clocks change, a damaged fingerprint file, a network error and the answers 409, 429,
403 and 404 from Trackunit.

## How I used AI

- AI agents (Claude and GPT models) wrote the code from 21 small tickets that I specified. I read every diff and
  agreed every commit.
- An AI review found a mistake in my first rule. The rule was "skip a bad record and send the rest". With REPLACE that
  deletes the skipped rental in Trackunit. It became the rule that holds the whole machine back.
- The AI wanted to stop a run whenever the number of records read was different from the ERP's total. I asked what the
  real problem is. Only missing records are a problem and the rule now stops only then.
- The AI's answer to a failed read was "the run stops". I asked for a reaction to each failure the ERP documents.
- The AI had left out the rental rates and the sender. I asked why and both were built.

## If I had 2 more days / 2 more weeks

**2 more days**

- Send to Trackunit from the run and remember only what Trackunit accepted.
- Handle a failed run in one place. A single run would then never print the ERP's error text and would end with an
  error code.
- Check in the connector that a machine belongs to the hire fleet. Today I trust the ERP's filter.
- Tell Trackunit when a machine leaves the hire fleet.
- Before a request drops a rental, ask the ERP for that one hire. That tells a deleted hire from one the read missed.
- Write the tests that are missing.

**2 more weeks**

- Put an interface in front of the ERP and one in front of the output. A second ERP vendor could then use the same
  rules.
- Faster updates. Read only the changed hires every few minutes and keep a full read every hour that corrects what the
  quick read misses.
- Build the metrics and the alert.
- Run it against a real installation's data and go through every skipped record with the customer.

## Time spent

About 4 hours on December 3rd, 15:30-20:30 with two breaks and about 20 minutes on December 4th, 08:00-08:20 for the
README.
