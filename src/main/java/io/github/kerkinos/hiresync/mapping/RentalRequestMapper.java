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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds one Rental API request for each machine from the ERP's machines, hires and accounts.
 * A hire or a hire line that cannot be sent is skipped and logged, never guessed.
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
        Map<String, Account> accountsByNumber = accounts.stream()
                .collect(Collectors.toMap(Account::accountNo, Function.identity()));

        // Every machine gets an entry, so each one gets a request even when no hire counts for it.
        Map<String, List<Rental>> rentalsByStockNumber = new HashMap<>();
        machines.forEach(machine -> rentalsByStockNumber.putIfAbsent(machine.stockNumber(), new ArrayList<>()));

        for (Hire hire : hires) {
            if (countsAsContract(hire)) {
                addRentalsOf(hire, accountsByNumber, rentalsByStockNumber);
            }
        }

        return machines.stream()
                .map(machine -> requestOf(machine, rentalsByStockNumber.get(machine.stockNumber()), now))
                .toList();
    }

    private static boolean countsAsContract(Hire hire) {
        return hire.kind() == Hire.Kind.HIRE
                && (hire.state() == Hire.State.CONFIRMED || hire.state() == Hire.State.CLOSED);
    }

    private void addRentalsOf(
            Hire hire, Map<String, Account> accountsByNumber, Map<String, List<Rental>> rentalsByStockNumber) {
        Account account = accountsByNumber.get(hire.customer().accountNo());
        if (account == null) {
            log.warn("Skipping hire {}: its customer account is not in the account list", hire.hireNumber());
            return;
        }
        SyncContract contract = contractOf(hire, customerOf(account));
        for (HireLine line : hire.lines()) {
            List<Rental> rentals = rentalsByStockNumber.get(line.stockNumber());
            if (rentals == null) {
                // The stock number is free text in older hires, so it stays out of the log.
                log.warn("Skipping line {} of hire {}: its stock number matches no machine",
                        line.lineNo(), hire.hireNumber());
                continue;
            }
            rentals.add(new Rental(itemOf(hire, line, contract, account.currencyCode()), line.pickupBooked()));
        }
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
