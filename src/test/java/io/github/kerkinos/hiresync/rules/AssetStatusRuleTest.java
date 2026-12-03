package io.github.kerkinos.hiresync.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AssetStatusRuleTest {

    private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
    private static final Instant LAST_WEEK = NOW.minus(Duration.ofDays(7));
    private static final Instant YESTERDAY = NOW.minus(Duration.ofDays(1));
    private static final Instant TOMORROW = NOW.plus(Duration.ofDays(1));
    private static final Instant NEXT_WEEK = NOW.plus(Duration.ofDays(7));

    // The ordinary case, and a null end must count as still out instead of failing.
    @Test
    void onRentWhenAPeriodHasStartedAndHasNoEnd() {
        var periods = List.of(new RentalPeriod(YESTERDAY, null, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.ON_RENT);
    }

    // The booked pickup is the only thing that tells PICK_UP_READY from ON_RENT; here the end is set and still ahead.
    @Test
    void pickUpReadyWhenThePeriodOutNowHasItsPickupBooked() {
        var periods = List.of(new RentalPeriod(YESTERDAY, TOMORROW, true));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.PICK_UP_READY);
    }

    // A hire that has not started yet reserves the machine without putting it on rent.
    @Test
    void reservedWhenNothingIsOutAndAPeriodStartsLater() {
        var periods = List.of(new RentalPeriod(TOMORROW, NEXT_WEEK, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.RESERVED);
    }

    // A machine back from a hire and in the workshop is not available, and the ended hire must not hide that.
    @Test
    void inRepairWhenNothingIsOutOrComingAndTheMachineIsInTheWorkshop() {
        var periods = List.of(new RentalPeriod(LAST_WEEK, YESTERDAY, false));

        assertThat(AssetStatusRule.statusOf(periods, true, NOW)).isEqualTo(AssetStatus.IN_REPAIR);
    }

    // A machine with no hire and no fault is the fallback, so it must come out as AVAILABLE and not null.
    @Test
    void availableWhenNoPeriodIsOutOrComingAndTheMachineIsNotInTheWorkshop() {
        assertThat(AssetStatusRule.statusOf(List.of(), false, NOW)).isEqualTo(AssetStatus.AVAILABLE);
    }

    // An ended hire with a pickup still marked as booked must not make the machine PICK_UP_READY.
    @Test
    void onRentWhenOnePeriodHasEndedAndAnotherIsOutNow() {
        var periods = List.of(
                new RentalPeriod(LAST_WEEK, YESTERDAY, true),
                new RentalPeriod(YESTERDAY, null, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.ON_RENT);
    }

    // One hire without a booked pickup keeps the machine out, so a pickup booked on the other hire is not enough.
    @Test
    void onRentWhenTwoPeriodsAreOutNowAndOnlyOneHasItsPickupBooked() {
        var periods = List.of(
                new RentalPeriod(YESTERDAY, null, true),
                new RentalPeriod(YESTERDAY, null, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.ON_RENT);
    }

    // The machine is ready for collection only when every hire that has it out has its pickup booked.
    @Test
    void pickUpReadyWhenTwoPeriodsAreOutNowAndBothHaveTheirPickupBooked() {
        var periods = List.of(
                new RentalPeriod(YESTERDAY, null, true),
                new RentalPeriod(YESTERDAY, TOMORROW, true));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.PICK_UP_READY);
    }

    // Only the periods out now count for the pickup: an ended or a coming hire without one must not hold it back.
    @Test
    void pickUpReadyWhenThePeriodOutNowHasItsPickupBookedAndOthersHaveNot() {
        var periods = List.of(
                new RentalPeriod(LAST_WEEK, YESTERDAY, false),
                new RentalPeriod(YESTERDAY, null, true),
                new RentalPeriod(TOMORROW, NEXT_WEEK, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.PICK_UP_READY);
    }

    // A booking for later must not turn a machine that is out today into RESERVED.
    @Test
    void onRentWhenOnePeriodIsOutNowAndAnotherStartsLater() {
        var periods = List.of(
                new RentalPeriod(YESTERDAY, null, false),
                new RentalPeriod(TOMORROW, NEXT_WEEK, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.ON_RENT);
    }

    // The booking decides: a machine in the workshop that is booked for later is RESERVED, not IN_REPAIR.
    @Test
    void reservedWhenAPeriodStartsLaterEvenIfTheMachineIsInTheWorkshop() {
        var periods = List.of(new RentalPeriod(TOMORROW, NEXT_WEEK, false));

        assertThat(AssetStatusRule.statusOf(periods, true, NOW)).isEqualTo(AssetStatus.RESERVED);
    }

    // The status changes with the clock, so the start is the first moment the machine is out.
    @Test
    void onRentWhenAPeriodStartsExactlyNow() {
        var periods = List.of(new RentalPeriod(NOW, null, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.ON_RENT);
    }

    // The status changes with the clock, so the end is the first moment the machine is no longer out.
    @Test
    void availableWhenAPeriodEndsExactlyNow() {
        var periods = List.of(new RentalPeriod(YESTERDAY, NOW, false));

        assertThat(AssetStatusRule.statusOf(periods, false, NOW)).isEqualTo(AssetStatus.AVAILABLE);
    }
}
