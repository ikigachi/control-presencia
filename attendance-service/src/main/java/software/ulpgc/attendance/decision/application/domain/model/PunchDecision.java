package software.ulpgc.attendance.decision.application.domain.model;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingType;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public sealed interface PunchDecision {
    CapturedPunch punch();

    sealed interface Accepted extends PunchDecision {
        AssignedPeriod period();
    }

    record EntryAccepted(CapturedPunch punch, AssignedPeriod period, Optional<UUID> missingExitFor) implements Accepted {
        public EntryAccepted {
            requirePunch(punch, period, TrackingType.ENTRY);
            Objects.requireNonNull(missingExitFor, "Missing exit reference is required");
            if (!period.contains(punch.event().ts()))
                throw new IllegalArgumentException("Entry must fall within the scheduled period");
        }

        public boolean lateArrival() {
            return punch.event().ts().isAfter(period.times().start());
        }
    }

    record ExitAccepted(CapturedPunch punch, AssignedPeriod period, UUID entryId) implements Accepted {
        public ExitAccepted {
            requirePunch(punch, period, TrackingType.EXIT);
            Objects.requireNonNull(entryId, "Matched entry id is required");
            if (!punch.event().ts().isAfter(period.times().start()) || entryId.equals(punch.eventId()))
                throw new IllegalArgumentException("Exit must follow a distinct entry in the scheduled period");
        }

        public boolean earlyDeparture() {
            return punch.event().ts().isBefore(period.times().end());
        }
    }

    record Rejected(CapturedPunch punch, Reason reason) implements PunchDecision {
        public Rejected {
            Objects.requireNonNull(punch, "Captured punch is required");
            Objects.requireNonNull(reason, "Rejection reason is required");
        }
    }

    enum Reason {
        NO_ASSIGNMENT,
        OUTSIDE_ASSIGNMENT_DATES,
        WRONG_BUILDING,
        OUTSIDE_WORKING_HOURS,
        DUPLICATE_EVENT,
        NON_CHRONOLOGICAL,
        DUPLICATE_ENTRY,
        ENTRY_ALREADY_OPEN,
        EXIT_WITHOUT_ENTRY,
        EXIT_WINDOW_EXPIRED
    }

    private static void requirePunch(CapturedPunch punch, AssignedPeriod period, TrackingType type) {
        Objects.requireNonNull(punch, "Captured punch is required");
        Objects.requireNonNull(period, "Assigned period is required");
        if (punch.event().type() != type || !punch.event().building().equals(period.building()))
            throw new IllegalArgumentException("Punch type and building must match the decision");
    }
}
