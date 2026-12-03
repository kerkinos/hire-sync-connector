package io.github.kerkinos.hiresync.mapping;

import io.github.kerkinos.hiresync.erp.Account;
import io.github.kerkinos.hiresync.erp.Hire;
import io.github.kerkinos.hiresync.erp.HireLine;
import io.github.kerkinos.hiresync.erp.Machine;
import io.github.kerkinos.hiresync.rental.SyncAsset;
import io.github.kerkinos.hiresync.rental.SyncContract;
import io.github.kerkinos.hiresync.rental.SyncContractItem;
import io.github.kerkinos.hiresync.rental.SyncCustomer;
import io.github.kerkinos.hiresync.rental.SyncRentalRate;
import io.github.kerkinos.hiresync.rental.SynchronizationRequest;
import io.github.kerkinos.hiresync.rules.AssetStatusRule;
import io.github.kerkinos.hiresync.rules.HireTimes;
import io.github.kerkinos.hiresync.rules.RentalPeriod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds one Rental API request for each machine from the ERP's machines, hires and accounts.
 * A machine gets a request only when every record that belongs to it can be sent; otherwise it gets none in this run,
 * the log says why, and Trackunit keeps what it has until the ERP is corrected.
 * A request replaces everything Trackunit holds about the machine, so one that left a record out would delete a rental
 * that still exists, and one that sent a wrong or overlapping period would show a customer another's machine.
 * A record that cannot be sent is skipped and logged, never guessed.
 * It keeps no state and reads no clock: the caller passes the current moment in.
 */
@Component
public class RentalRequestMapper {

    private static final Logger log = LoggerFactory.getLogger(RentalRequestMapper.class);

    // The ERP's lists have no fixed order, and the same data must always give the same request.
    private static final Comparator<SyncContractItem> BY_ON_RENT_DATE_THEN_REFERENCE = Comparator
            .comparing(SyncContractItem::onRentDate)
            .thenComparing(SyncContractItem::externalReference);

    private final ZoneId erpZone;

    public RentalRequestMapper(@Value("${erp.time-zone}") ZoneId erpZone) {
        this.erpZone = erpZone;
    }

    public List<SynchronizationRequest> toRequests(
            List<Machine> machines, List<Hire> hires, List<Account> accounts, Instant now) {
        // The ERP's lists are read page by page, so a record can arrive twice; the first one counts.
        // An account with no number cannot be told from another, so a hire never resolves to it.
        Map<String, Account> accountsByNumber = accounts.stream()
                .filter(account -> account.accountNo() != null && !account.accountNo().isBlank())
                .collect(Collectors.toMap(Account::accountNo, Function.identity(), (first, second) -> first));

        // Every machine gets an entry, so each one gets a request even when no hire counts for it.
        Map<String, List<Rental>> rentalsByStockNumber = new HashMap<>();
        machines.forEach(machine -> rentalsByStockNumber.putIfAbsent(machine.stockNumber(), new ArrayList<>()));

        Set<String> heldBack = new HashSet<>();
        for (List<Hire> copies : copiesByHireId(hires)) {
            if (copies.size() > 1) {
                holdBackMachinesOf(copies, "it was read more than once with different content", heldBack);
            } else {
                addRentalsOf(copies.get(0), accountsByNumber, rentalsByStockNumber, heldBack);
            }
        }
        rentalsByStockNumber.forEach(
                (stockNumber, rentals) -> holdBackIfCustomersOverlap(stockNumber, rentals, heldBack));

        return machines.stream()
                .filter(machine -> !heldBack.contains(machine.stockNumber()))
                .map(machine -> requestOf(machine, rentalsByStockNumber.get(machine.stockNumber()), now))
                .toList();
    }

    // A hire can arrive twice. Equal copies count as one; copies that differ cannot be told apart, so they are kept.
    private static Collection<List<Hire>> copiesByHireId(List<Hire> hires) {
        return hires.stream()
                .distinct()
                .collect(Collectors.groupingBy(Hire::hireId, LinkedHashMap::new, Collectors.toList()))
                .values();
    }

    private void addRentalsOf(Hire hire, Map<String, Account> accountsByNumber,
            Map<String, List<Rental>> rentalsByStockNumber, Set<String> heldBack) {
        List<String> missing = missingFieldsOf(hire);
        if (!missing.isEmpty()) {
            holdBackMachinesOf(List.of(hire), "it has no " + String.join(", ", missing), heldBack);
            return;
        }
        if (!countsAsContract(hire)) {
            return;
        }
        Account account = accountsByNumber.get(hire.customer().accountNo());
        if (account == null) {
            holdBackMachinesOf(List.of(hire), "its customer account is not in the account list", heldBack);
            return;
        }
        addLinesOf(hire, account, rentalsByStockNumber, heldBack);
    }

    // The vendor's schema calls these required, yet a record can arrive without them, and what it means is a guess.
    private static List<String> missingFieldsOf(Hire hire) {
        List<String> missing = new ArrayList<>();
        if (hire.kind() == null) {
            missing.add("kind");
        }
        if (hire.state() == null) {
            missing.add("state");
        }
        if (hire.customer() == null) {
            missing.add("customer");
        }
        if (hire.startDate() == null) {
            missing.add("start date");
        }
        if (hire.lines() == null) {
            missing.add("lines");
        }
        return missing;
    }

    private static boolean countsAsContract(Hire hire) {
        return hire.kind() == Hire.Kind.HIRE
                && (hire.state() == Hire.State.CONFIRMED || hire.state() == Hire.State.CLOSED);
    }

    // None of the lines of the hire, in any of its copies, is sent. A stock number that matches no machine holds
    // nothing back.
    private static void holdBackMachinesOf(List<Hire> copies, String reason, Set<String> heldBack) {
        log.warn("Skipping hire {} and holding back the machines on its lines: {}", copies.get(0).hireNumber(), reason);
        for (Hire copy : copies) {
            if (copy.lines() != null) {
                copy.lines().forEach(line -> heldBack.add(line.stockNumber()));
            }
        }
    }

    private void addLinesOf(Hire hire, Account account,
            Map<String, List<Rental>> rentalsByStockNumber, Set<String> heldBack) {
        SyncContract contract = contractOf(hire, customerOf(account));
        for (HireLine line : hire.lines()) {
            List<Rental> rentals = rentalsByStockNumber.get(line.stockNumber());
            if (rentals == null) {
                // The stock number is free text in older hires, so it stays out of the log.
                log.warn("Skipping line {} of hire {}: its stock number matches no machine",
                        line.lineNo(), hire.hireNumber());
                continue;
            }
            SyncContractItem item = itemOf(hire, line, contract, account.currencyCode());
            if (endsBeforeItStarts(item)) {
                log.warn("Skipping line {} of hire {} and holding back its machine: it is returned before it starts",
                        line.lineNo(), hire.hireNumber());
                heldBack.add(line.stockNumber());
                continue;
            }
            rentals.add(new Rental(item, line.pickupBooked()));
        }
    }

    // Trackunit refuses a period that ends before it starts.
    private static boolean endsBeforeItStarts(SyncContractItem item) {
        return item.offRentDate() != null && item.offRentDate().isBefore(item.onRentDate());
    }

    // Overlaps of one customer are harmless and sent as they are; those of two customers would show one of them
    // a period that belongs to the other, so the connector checks them itself.
    private static void holdBackIfCustomersOverlap(String stockNumber, List<Rental> rentals, Set<String> heldBack) {
        for (int i = 0; i < rentals.size(); i++) {
            for (int j = i + 1; j < rentals.size(); j++) {
                SyncContractItem first = rentals.get(i).item();
                SyncContractItem second = rentals.get(j).item();
                if (overlap(first, second) && !accountNoOf(first).equals(accountNoOf(second))) {
                    log.error("Holding back machine {}: hires {} and {} of different customers overlap",
                            stockNumber, first.contract().contractNumber(), second.contract().contractNumber());
                    heldBack.add(stockNumber);
                    return;
                }
            }
        }
    }

    // Each starts before the other ends. An item with no off-rent date never ends, and one that ends exactly when
    // the other starts does not overlap it.
    private static boolean overlap(SyncContractItem first, SyncContractItem second) {
        return startsBeforeEndOf(first, second) && startsBeforeEndOf(second, first);
    }

    private static boolean startsBeforeEndOf(SyncContractItem item, SyncContractItem other) {
        return other.offRentDate() == null || item.onRentDate().isBefore(other.offRentDate());
    }

    private static String accountNoOf(SyncContractItem item) {
        return item.contract().customer().externalReference();
    }

    private SyncContractItem itemOf(Hire hire, HireLine line, SyncContract contract, String currencyCode) {
        return new SyncContractItem(
                hire.hireId() + "-" + line.lineNo(),
                onRentDateOf(hire, line),
                offRentDateOf(line),
                contract,
                rentalRateOf(line, currencyCode));
    }

    // The interval is the one field Trackunit requires, so without a rate period there is no rate.
    // Without a price the rate keeps its interval alone: a currency would price nothing.
    private static SyncRentalRate rentalRateOf(HireLine line, String currencyCode) {
        if (line.ratePeriod() == null) {
            return null;
        }
        String interval = intervalOf(line.ratePeriod());
        if (line.unitPrice() == null) {
            return new SyncRentalRate(interval, null, null);
        }
        return new SyncRentalRate(interval, line.unitPrice(), currencyCode);
    }

    private static String intervalOf(HireLine.RatePeriod ratePeriod) {
        return switch (ratePeriod) {
            case HOUR -> "HOURLY";
            case DAY -> "DAILY";
            case WEEK -> "WEEKLY";
            case MONTH -> "MONTHLY";
            case FIXED -> "FIXED";
        };
    }

    private Instant onRentDateOf(Hire hire, HireLine line) {
        if (line.startDate() == null) {
            return HireTimes.startOf(hire.startDate(), hire.startTime(), erpZone);
        }
        return HireTimes.startOf(line.startDate(), line.startTime(), erpZone);
    }

    // A rental ends only when the line has a returned date, so the end is never left empty after a return.
    private Instant offRentDateOf(HireLine line) {
        if (line.returnedDate() == null) {
            return null;
        }
        return HireTimes.endOf(line.returnedDate(), line.returnedTime(), erpZone);
    }

    private SyncContract contractOf(Hire hire, SyncCustomer customer) {
        return new SyncContract(
                String.valueOf(hire.hireId()),
                hire.hireNumber(),
                hire.orderRef(),
                HireTimes.startOf(hire.startDate(), hire.startTime(), erpZone),
                contractStatusOf(hire),
                erpZone.getId(),
                customer);
    }

    private static String contractStatusOf(Hire hire) {
        return switch (hire.state()) {
            case CONFIRMED -> "OPEN";
            case CLOSED -> "COMPLETED";
            case UNCONFIRMED, CANCELLED -> throw new IllegalArgumentException(
                    "A " + hire.state() + " hire has no contract status");
        };
    }

    private static SyncCustomer customerOf(Account account) {
        return new SyncCustomer(account.accountNo(), account.name(), customerTypeOf(account));
    }

    private static String customerTypeOf(Account account) {
        return account.accountType() == Account.AccountType.TRADE ? "CONTRACTOR" : "OTHER";
    }

    private static SynchronizationRequest requestOf(Machine machine, List<Rental> rentals, Instant now) {
        List<SyncContractItem> items = rentals.stream()
                .map(Rental::item)
                .sorted(BY_ON_RENT_DATE_THEN_REFERENCE)
                .toList();
        String status = statusOf(machine, rentals, now);
        return new SynchronizationRequest(new SyncAsset(machine.stockNumber(), "EXTERNAL_REFERENCE", status, items));
    }

    private static String statusOf(Machine machine, List<Rental> rentals, Instant now) {
        List<RentalPeriod> periods = rentals.stream()
                .map(rental -> new RentalPeriod(
                        rental.item().onRentDate(), rental.item().offRentDate(), rental.pickupBooked()))
                .toList();
        boolean inWorkshop = machine.state() == Machine.State.IN_WORKSHOP;
        return AssetStatusRule.statusOf(periods, inWorkshop, now).name();
    }

    // The item as sent, with the one thing the status needs that the item does not carry.
    private record Rental(SyncContractItem item, boolean pickupBooked) {
    }
}
