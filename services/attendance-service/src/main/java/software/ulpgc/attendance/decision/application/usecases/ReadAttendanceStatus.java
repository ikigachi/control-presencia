package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.application.ports.output.RegistrationLookup;
import software.ulpgc.attendance.decision.application.domain.model.AssignedPeriod;
import software.ulpgc.attendance.decision.application.domain.model.AttendancePresence;
import software.ulpgc.attendance.decision.application.domain.model.AttendancePresence.State;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.ports.output.AttendanceStatusReader;
import software.ulpgc.attendance.decision.application.ports.output.AttendanceStatusReader.SavedDecision;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public final class ReadAttendanceStatus {
    private final AttendanceStatusReader source;
    private final RegistrationLookup employees;
    private final Clock clock;

    public ReadAttendanceStatus(AttendanceStatusReader source, RegistrationLookup employees, Clock clock) {
        this.source = source;
        this.employees = employees;
        this.clock = clock;
    }

    public Optional<SavedDecision> findDecision(UUID eventId) throws IOException {
        return source.findDecision(eventId);
    }

    public Optional<AttendancePresence> presence(String employee) throws IOException, InterruptedException {
        ScheduleAssignment.requireDirectoryId(employee, "Employee");
        Instant now = clock.instant();
        var inputs = source.readPresence(employee, now);
        var calendar = new EffectiveCalendar(employee, inputs.calendars());
        if (calendar.isEmpty() && employees.findStatus(employee) == RegistrationLookup.Status.NOT_FOUND)
            return Optional.empty();

        var latest = inputs.latestAccepted().orElse(null);
        if (latest instanceof EntryAccepted entry && !calendar.exitWindowExpired(entry.period(), now)) {
            State state = now.isBefore(entry.period().times().end()) ? State.PRESENT : State.PENDING_EXIT;
            return Optional.of(forPeriod(employee, now, entry.period(), state));
        }

        var current = calendar.periodsContaining(now);
        if (!current.isEmpty()) {
            var period = current.getFirst();
            State state = latest instanceof ExitAccepted exit && exit.period().equals(period)
                    ? State.OFF_DUTY : State.AWAITING_ENTRY;
            return Optional.of(forPeriod(employee, now, period, state));
        }

        var assignment = calendar.assignmentsOn(now).stream().findFirst().map(value -> value.assignment());
        return Optional.of(new AttendancePresence(employee, State.OFF_DUTY,
                assignment.map(value -> LocalDate.ofInstant(now, value.schedule().schedule().zone())),
                assignment.map(ScheduleAssignment::building), now));
    }

    private static AttendancePresence forPeriod(String employee, Instant now, AssignedPeriod period, State state) {
        return new AttendancePresence(employee, state, Optional.of(period.workDate()), Optional.of(period.building()), now);
    }
}
