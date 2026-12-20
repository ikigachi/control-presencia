package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Reason;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Rejected;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class EvaluatePunch {
    private static final Duration EXIT_GRACE = Duration.ofHours(1);

    public PunchDecision evaluate(CapturedPunch punch, List<AssignmentCalendar> assignments,
                                  Optional<Accepted> lastAccepted) {
        if (lastAccepted.isPresent()) {
            var previous = lastAccepted.get().punch();
            if (!punch.event().employee().equals(previous.event().employee()))
                throw new IllegalArgumentException("Previous decision must belong to the same employee");
            if (punch.eventId().equals(previous.eventId()))
                return new Rejected(punch, Reason.DUPLICATE_EVENT);
            if (!punch.event().ts().isAfter(previous.event().ts()))
                return new Rejected(punch, Reason.NON_CHRONOLOGICAL);
        }
        var calendar = new EffectiveCalendar(punch.event().employee(), assignments);
        return punch.event().type() == TrackingType.ENTRY
                ? evaluateEntry(punch, calendar, lastAccepted)
                : evaluateExit(punch, calendar, lastAccepted);
    }

    private static PunchDecision evaluateEntry(CapturedPunch punch, EffectiveCalendar calendar, Optional<Accepted> previous) {
        if (calendar.isEmpty())
            return new Rejected(punch, Reason.NO_ASSIGNMENT);
        var active = calendar.periodsContaining(punch.event().ts());
        if (active.size() > 1)
            throw new IllegalArgumentException("Employee has overlapping scheduled periods");
        if (active.isEmpty()) {
            var scheduledToday = calendar.assignmentsOn(punch.event().ts());
            if (scheduledToday.isEmpty())
                return new Rejected(punch, Reason.OUTSIDE_ASSIGNMENT_DATES);
            if (scheduledToday.stream().noneMatch(value -> value.assignment().building().equals(punch.event().building())))
                return new Rejected(punch, Reason.WRONG_BUILDING);
            return new Rejected(punch, Reason.OUTSIDE_WORKING_HOURS);
        }

        var period = active.getFirst();
        if (!period.building().equals(punch.event().building()))
            return new Rejected(punch, Reason.WRONG_BUILDING);
        if (previous.filter(value -> value.period().equals(period)).isPresent())
            return new Rejected(punch, Reason.DUPLICATE_ENTRY);

        Optional<UUID> missingExit = Optional.empty();
        if (previous.orElse(null) instanceof EntryAccepted open) {
            if (period.times().start().isBefore(open.period().times().end()))
                return new Rejected(punch, Reason.ENTRY_ALREADY_OPEN);
            missingExit = Optional.of(open.punch().eventId());
        }
        return new EntryAccepted(punch, period, missingExit);
    }

    private static PunchDecision evaluateExit(CapturedPunch punch, EffectiveCalendar calendar, Optional<Accepted> previous) {
        if (!(previous.orElse(null) instanceof EntryAccepted open))
            return new Rejected(punch, Reason.EXIT_WITHOUT_ENTRY);
        var period = open.period();
        if (!period.building().equals(punch.event().building()))
            return new Rejected(punch, Reason.WRONG_BUILDING);
        var time = punch.event().ts();
        if (time.isAfter(period.times().end().plus(EXIT_GRACE))
                || calendar.startsAnotherPeriodBy(period.times().start(), time))
            return new Rejected(punch, Reason.EXIT_WINDOW_EXPIRED);
        return new ExitAccepted(punch, period, open.punch().eventId());
    }
}
