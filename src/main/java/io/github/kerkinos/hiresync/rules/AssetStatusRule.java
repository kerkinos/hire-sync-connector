package io.github.kerkinos.hiresync.rules;

import java.time.Instant;
import java.util.List;

/** Works out a machine's asset status from its hire data. */
public final class AssetStatusRule {

    private AssetStatusRule() {
    }

    // A period is "out now" when it has started (its start is at or before now) and has not ended (its end is null or
    // after now). The rule, in the order it is applied:
    // 1. If any period is out now, the status is PICK_UP_READY when every period that is out now has its pickup booked,
    //    otherwise ON_RENT.
    // 2. Otherwise, if any period starts after now, the machine is RESERVED.
    // 3. Otherwise, if the machine is in the workshop, it is IN_REPAIR.
    // 4. Otherwise it is AVAILABLE.
    // Nothing is kept between calls: the status comes from all the periods and the moment passed in, so a change to
    // one hire, or the clock passing a start or an end, can change the result on the next call.
    public static AssetStatus statusOf(List<RentalPeriod> periods, boolean inWorkshop, Instant now) {
        List<RentalPeriod> outNow = periods.stream()
                .filter(p -> !p.start().isAfter(now) && (p.end() == null || p.end().isAfter(now)))
                .toList();
        if (!outNow.isEmpty()) {
            boolean everyPickupBooked = outNow.stream().allMatch(RentalPeriod::pickupBooked);
            return everyPickupBooked ? AssetStatus.PICK_UP_READY : AssetStatus.ON_RENT;
        }
        if (periods.stream().anyMatch(p -> p.start().isAfter(now))) {
            return AssetStatus.RESERVED;
        }
        if (inWorkshop) {
            return AssetStatus.IN_REPAIR;
        }
        return AssetStatus.AVAILABLE;
    }
}
