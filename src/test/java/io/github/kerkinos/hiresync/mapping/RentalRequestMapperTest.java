package io.github.kerkinos.hiresync.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kerkinos.hiresync.erp.Account;
import io.github.kerkinos.hiresync.erp.Hire;
import io.github.kerkinos.hiresync.erp.HireCustomer;
import io.github.kerkinos.hiresync.erp.HireLine;
import io.github.kerkinos.hiresync.erp.Machine;
import io.github.kerkinos.hiresync.rental.SyncAsset;
import io.github.kerkinos.hiresync.rental.SyncContract;
import io.github.kerkinos.hiresync.rental.SyncContractItem;
import io.github.kerkinos.hiresync.rental.SyncCustomer;
import io.github.kerkinos.hiresync.rental.SyncRentalRate;
import io.github.kerkinos.hiresync.rental.SynchronizationRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RentalRequestMapperTest {

    private static final Instant NOW = Instant.parse("2026-07-15T12:00:00Z");
    private static final LocalDate JULY_1 = LocalDate.of(2026, 7, 1);
    private static final LocalDate JULY_2 = LocalDate.of(2026, 7, 2);
    private static final LocalDate JULY_3 = LocalDate.of(2026, 7, 3);
    private static final Account TRADE_ACCOUNT = account("A-3301", Account.AccountType.TRADE);

    private final RentalRequestMapper mapper = new RentalRequestMapper(ZoneId.of("Europe/London"));
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    // The ordinary case from end to end: 08:00 London time in July must go out as 07:00 UTC.
    @Test
    void confirmedHireWithALineStillOutGivesAnOnRentRequest() {
        var hire = confirmedHire(1001, "A-3301", line(2, "EX-100", JULY_1));

        var requests = mapper.toRequests(List.of(machine("EX-100")), List.of(hire), List.of(TRADE_ACCOUNT), NOW);

        var onRent = Instant.parse("2026-07-01T07:00:00Z");
        var customer = new SyncCustomer("A-3301", "Customer A-3301", "CONTRACTOR");
        var contract = new SyncContract("1001", "H-1001", "PO-77", onRent, "OPEN", "Europe/London", customer);
        var item = new SyncContractItem("1001-2", onRent, null, contract, null);
        assertThat(requests).containsExactly(
                new SynchronizationRequest(new SyncAsset("EX-100", "EXTERNAL_REFERENCE", "ON_RENT", List.of(item))));
    }

    // An end date wrongly left empty would keep the customer's access for ever, so a returned line must always end.
    @Test
    void lineWithAReturnedDateGetsAnOffRentDateAtTheReturnedDateAndTime() {
        var returnedWithTime = new HireLine(1, "EX-100", JULY_2, LocalTime.of(9, 0), JULY_3, LocalTime.of(17, 30),
                false, HireLine.RatePeriod.DAY, null);
        var returnedWithoutTime = new HireLine(2, "EX-200", JULY_2, LocalTime.of(9, 0), JULY_3, null,
                false, HireLine.RatePeriod.DAY, null);
        var hire = hire(1002, Hire.Kind.HIRE, Hire.State.CLOSED, "A-3301", returnedWithTime, returnedWithoutTime);
        var inWorkshop = new Machine(2, "EX-100", null, Machine.Fleet.HIRE, Machine.State.IN_WORKSHOP);
        var machines = List.of(inWorkshop, machine("EX-200"));

        var requests = mapper.toRequests(machines, List.of(hire), List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests).extracting(request -> request.asset().status()).containsExactly("IN_REPAIR", "AVAILABLE");
        var items = requests.stream().flatMap(request -> request.asset().contractItems().stream()).toList();
        assertThat(items).extracting(SyncContractItem::offRentDate)
                .containsExactly(Instant.parse("2026-07-03T16:30:00Z"), Instant.parse("2026-07-03T22:59:59Z"));
        assertThat(items).extracting(item -> item.contract().status()).containsOnly("COMPLETED");
    }

    // Only confirmed and closed hires are contracts, so none of these may put the machine on rent.
    @Test
    void quoteUnconfirmedAndCancelledHiresAddNoItem() {
        var quote = hire(1, Hire.Kind.QUOTE, Hire.State.CONFIRMED, "A-3301", line(1, "EX-100", JULY_1));
        var unconfirmed = hire(2, Hire.Kind.HIRE, Hire.State.UNCONFIRMED, "A-3301", line(1, "EX-100", JULY_1));
        var cancelled = hire(3, Hire.Kind.HIRE, Hire.State.CANCELLED, "A-3301", line(1, "EX-100", JULY_1));

        var requests = mapper.toRequests(
                List.of(machine("EX-100")), List.of(quote, unconfirmed, cancelled), List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests).containsExactly(
                new SynchronizationRequest(new SyncAsset("EX-100", "EXTERNAL_REFERENCE", "AVAILABLE", List.of())));
    }

    // The vendor spec allows a line with no start date; it must start with the hire, not be dropped or start at midnight.
    @Test
    void lineWithoutAStartDateStartsWhenTheHireStarts() {
        var line = new HireLine(1, "EX-100", null, null, null, null, false, HireLine.RatePeriod.DAY, null);
        var hire = confirmedHire(1004, "A-3301", line);

        var requests = mapper.toRequests(List.of(machine("EX-100")), List.of(hire), List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests.get(0).asset().contractItems()).extracting(SyncContractItem::onRentDate)
                .containsExactly(Instant.parse("2026-07-01T07:00:00Z"));
    }

    // A record that cannot be sent is skipped, and it must not stop the rest of its hire or the other hires.
    @Test
    void lineWithAnUnknownStockNumberAndHireWithAnUnknownAccountAreSkipped() {
        var pickupBooked = new HireLine(2, "EX-100", JULY_1, LocalTime.of(8, 0), null, null,
                true, HireLine.RatePeriod.DAY, null);
        var unknownStockNumber = confirmedHire(1005, "A-3301", line(1, "NO-SUCH-STOCK", JULY_1), pickupBooked);
        var unknownAccount = confirmedHire(1006, "A-0000", line(1, "EX-200", JULY_1));
        var machines = List.of(machine("EX-100"), machine("EX-200"));

        var requests = mapper.toRequests(machines, List.of(unknownStockNumber, unknownAccount),
                List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests).extracting(request -> request.asset().status())
                .containsExactly("PICK_UP_READY", "AVAILABLE");
        assertThat(requests.get(0).asset().contractItems()).extracting(SyncContractItem::externalReference)
                .containsExactly("1005-2");
        assertThat(requests.get(1).asset().contractItems()).isEmpty();
    }

    // Trackunit accepts only its own customer types, so every account type, and none, must map to one of them.
    @Test
    void onlyATradeAccountIsAContractorAndEveryOtherAccountIsOther() {
        var accounts = List.of(
                account("A-1", Account.AccountType.TRADE),
                account("A-2", Account.AccountType.PRIVATE),
                account("A-3", Account.AccountType.INTERNAL),
                account("A-4", Account.AccountType.SUPPLIER),
                account("A-5", null));
        var hires = List.of(
                confirmedHire(1, "A-1", line(1, "EX-100", JULY_1)),
                confirmedHire(2, "A-2", line(1, "EX-100", JULY_1)),
                confirmedHire(3, "A-3", line(1, "EX-100", JULY_1)),
                confirmedHire(4, "A-4", line(1, "EX-100", JULY_1)),
                confirmedHire(5, "A-5", line(1, "EX-100", JULY_1)));

        var requests = mapper.toRequests(List.of(machine("EX-100")), hires, accounts, NOW);

        assertThat(requests.get(0).asset().contractItems())
                .extracting(item -> item.contract().customer().type())
                .containsExactly("CONTRACTOR", "OTHER", "OTHER", "OTHER", "OTHER");
    }

    // The ERP's lists have no fixed order and the next run compares requests, so the same data must give the same order.
    @Test
    void itemsAreSortedByOnRentDateAndThenByExternalReference() {
        var hires = List.of(
                confirmedHire(1003, "A-3301", line(1, "EX-100", JULY_1)),
                confirmedHire(1001, "A-3301", line(2, "EX-100", JULY_2)),
                confirmedHire(1002, "A-3301", line(1, "EX-100", JULY_1)));

        var requests = mapper.toRequests(List.of(machine("EX-100")), hires, List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests.get(0).asset().contractItems()).extracting(SyncContractItem::externalReference)
                .containsExactly("1002-1", "1003-1", "1001-2");
    }

    // Trackunit accepts only its own interval names, so each rate period needs its own, with the price and currency.
    @Test
    void eachRatePeriodGivesItsOwnIntervalWithTheLinePriceAndTheAccountCurrency() {
        var hire = confirmedHire(1007, "A-3301",
                ratedLine(1, HireLine.RatePeriod.HOUR, new BigDecimal("12.50")),
                ratedLine(2, HireLine.RatePeriod.DAY, new BigDecimal("90.00")),
                ratedLine(3, HireLine.RatePeriod.WEEK, new BigDecimal("540.0")),
                ratedLine(4, HireLine.RatePeriod.MONTH, new BigDecimal("1800.0")),
                ratedLine(5, HireLine.RatePeriod.FIXED, new BigDecimal("250.0")));

        var requests = mapper.toRequests(List.of(machine("EX-100")), List.of(hire), List.of(TRADE_ACCOUNT), NOW);

        assertThat(requests.get(0).asset().contractItems()).extracting(SyncContractItem::rentalRate).containsExactly(
                new SyncRentalRate("HOURLY", new BigDecimal("12.50"), "GBP"),
                new SyncRentalRate("DAILY", new BigDecimal("90.00"), "GBP"),
                new SyncRentalRate("WEEKLY", new BigDecimal("540.0"), "GBP"),
                new SyncRentalRate("MONTHLY", new BigDecimal("1800.0"), "GBP"),
                new SyncRentalRate("FIXED", new BigDecimal("250.0"), "GBP"));
    }

    // The interval is required and the price optional: no rate period gives no rate, no price keeps the interval.
    @Test
    void lineWithoutARatePeriodHasNoRentalRateAndLineWithoutAPriceHasTheIntervalOnly() {
        var hire = confirmedHire(1008, "A-3301",
                ratedLine(1, null, new BigDecimal("100.0")),
                ratedLine(2, HireLine.RatePeriod.DAY, null));

        var requests = mapper.toRequests(List.of(machine("EX-100")), List.of(hire), List.of(TRADE_ACCOUNT), NOW);

        var items = requests.get(0).asset().contractItems();
        assertThat(items).extracting(SyncContractItem::rentalRate)
                .containsExactly(null, new SyncRentalRate("DAILY", null, null));
        // As JSON, because comparing records would not notice a "unitPrice":null written for a missing price.
        assertThat(jsonMapper.writeValueAsString(items.get(1))).contains("\"rentalRate\":{\"interval\":\"DAILY\"}");
    }

    private static Machine machine(String stockNumber) {
        return new Machine(1, stockNumber, null, Machine.Fleet.HIRE, Machine.State.IN_YARD);
    }

    private static Account account(String accountNo, Account.AccountType type) {
        return new Account(accountNo, "Customer " + accountNo, type, "GBP");
    }

    // A line that starts at 08:00 on the given day, has not been returned and has no rate.
    private static HireLine line(int lineNo, String stockNumber, LocalDate startDate) {
        return new HireLine(lineNo, stockNumber, startDate, LocalTime.of(8, 0), null, null,
                false, null, null);
    }

    // A line on EX-100 that starts at 08:00 on 1 July, has not been returned and has the given rate.
    private static HireLine ratedLine(int lineNo, HireLine.RatePeriod ratePeriod, BigDecimal unitPrice) {
        return new HireLine(lineNo, "EX-100", JULY_1, LocalTime.of(8, 0), null, null, false, ratePeriod, unitPrice);
    }

    private static Hire confirmedHire(long hireId, String accountNo, HireLine... lines) {
        return hire(hireId, Hire.Kind.HIRE, Hire.State.CONFIRMED, accountNo, lines);
    }

    // A hire that starts at 08:00 on 1 July.
    private static Hire hire(long hireId, Hire.Kind kind, Hire.State state, String accountNo, HireLine... lines) {
        return new Hire(hireId, "H-" + hireId, kind, state, new HireCustomer(accountNo, "Customer " + accountNo),
                "PO-77", JULY_1, LocalTime.of(8, 0), List.of(lines));
    }
}
