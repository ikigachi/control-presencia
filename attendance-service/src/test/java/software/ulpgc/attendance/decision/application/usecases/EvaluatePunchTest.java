package software.ulpgc.attendance.decision.application.usecases;

import org.junit.jupiter.api.Test;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Reason;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Rejected;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleAssignment;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.domain.model.WorkPeriod;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;

class EvaluatePunchTest {
    private static final String HOTEL = "hotel-001";
    private static final String EMPLOYEE = "employee-001";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 14);
    private static final ZoneId CANARY = ZoneId.of("Atlantic/Canary");

    private final EvaluatePunch evaluate = new EvaluatePunch();

    @Test
    void acceptsLateArrivalAndEarlyDepartureForTheSameScheduledPeriod() {
        var calendar = calendar(DATE, DATE, daytime("08:00", "16:00"));
        var entry = entry(punch("2026-12-14T08:15:00Z", ENTRY), calendar);
        assertTrue(entry.lateArrival());
        assertEquals(2, entry.period().scheduleVersion());
        assertEquals(DATE, entry.period().workDate());

        var exit = assertInstanceOf(ExitAccepted.class,
                decide(punch("2026-12-14T15:45:00Z", EXIT), calendar, entry));
        assertEquals(entry.period(), exit.period());
        assertEquals(entry.punch().eventId(), exit.entryId());
        assertTrue(exit.earlyDeparture());
    }

    @Test
    void rejectsDuplicateEntriesWithOrWithoutAnOpenEntryAndKeepsTheOriginal() {
        var calendar = calendar(DATE, DATE, daytime("08:00", "16:00"));
        var open = entry(punch("2026-12-14T08:00:00Z", ENTRY), calendar);
        assertFalse(open.lateArrival());
        assertReason(Reason.DUPLICATE_ENTRY, decide(punch("2026-12-14T09:00:00Z", ENTRY), calendar, open));

        var closed = assertInstanceOf(ExitAccepted.class,
                decide(punch("2026-12-14T12:00:00Z", EXIT), calendar, open));
        assertEquals(open.punch().eventId(), closed.entryId());
        assertReason(Reason.DUPLICATE_ENTRY, decide(punch("2026-12-14T13:00:00Z", ENTRY), calendar, closed));
        assertReason(Reason.EXIT_WITHOUT_ENTRY, decide(punch("2026-12-14T14:00:00Z", EXIT), calendar, closed));
    }

    @Test
    void rejectsReplayAndExitsAtOrBeforeTheAcceptedEntry() {
        var calendar = calendar(DATE, DATE, daytime("08:00", "16:00"));
        var original = punch("2026-12-14T08:15:00Z", ENTRY);
        var open = entry(original, calendar);
        assertReason(Reason.DUPLICATE_EVENT, decide(original, calendar, open));
        assertReason(Reason.NON_CHRONOLOGICAL, decide(punch("2026-12-14T08:15:00Z", EXIT), calendar, open));
        assertReason(Reason.NON_CHRONOLOGICAL, decide(punch("2026-12-14T08:14:59Z", EXIT), calendar, open));
    }

    @Test
    void distinguishesMissingAssignmentDatesBuildingAndSplitGap() {
        var calendar = calendar(DATE, DATE, daytime("10:00", "14:00"), daytime("18:00", "22:00"));
        var start = punch("2026-12-14T10:00:00Z", ENTRY);
        assertReason(Reason.NO_ASSIGNMENT, evaluate.evaluate(start, List.of(), Optional.empty()));
        assertReason(Reason.OUTSIDE_ASSIGNMENT_DATES, decide(punch("2026-12-15T10:00:00Z", ENTRY), calendar, null));
        assertReason(Reason.WRONG_BUILDING, decide(punch("2026-12-14T10:00:00Z", ENTRY, "hotel-002"), calendar, null));
        assertReason(Reason.OUTSIDE_WORKING_HOURS, decide(punch("2026-12-14T14:00:00Z", ENTRY), calendar, null));
        assertReason(Reason.EXIT_WITHOUT_ENTRY, decide(punch("2026-12-14T11:00:00Z", EXIT), calendar, null));
        assertInstanceOf(EntryAccepted.class, decide(punch("2026-12-14T18:00:00Z", ENTRY), calendar, null));
    }

    @Test
    void closesAnOvernightPeriodOnTheNextLocalDateAfterTheAssignmentEnds() {
        LocalDate summer = LocalDate.of(2026, 7, 14);
        var calendar = calendar(summer, summer, WorkPeriod.endingNextDay(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        var open = entry(punch("2026-07-14T23:30:00Z", ENTRY), calendar);
        assertEquals(summer, open.period().workDate());
        assertReason(Reason.WRONG_BUILDING, decide(punch("2026-07-15T05:00:00Z", EXIT, "hotel-002"), calendar, open));
        var exit = assertInstanceOf(ExitAccepted.class, decide(punch("2026-07-15T05:00:00Z", EXIT), calendar, open));
        assertEquals(summer, exit.period().workDate());
        assertFalse(exit.earlyDeparture());
    }

    @Test
    void allowsExactlyOneHourAfterThePeriodEnds() {
        var calendar = calendar(DATE, DATE, daytime("08:00", "16:00"));
        var entry = entry(punch("2026-12-14T08:00:00Z", ENTRY), calendar);
        assertInstanceOf(ExitAccepted.class, decide(punch("2026-12-14T17:00:00Z", EXIT), calendar, entry));
        assertReason(Reason.EXIT_WINDOW_EXPIRED, decide(punch("2026-12-14T17:00:01Z", EXIT), calendar, entry));
    }

    @Test
    void capsTheExitWindowAtTheNextPeriodAndLinksTheMissingExit() {
        var calendar = calendar(DATE, DATE, daytime("08:00", "12:00"), daytime("12:30", "16:00"));
        var morning = entry(punch("2026-12-14T08:00:00Z", ENTRY), calendar);
        assertInstanceOf(ExitAccepted.class, decide(punch("2026-12-14T12:29:59Z", EXIT), calendar, morning));
        assertReason(Reason.EXIT_WINDOW_EXPIRED, decide(punch("2026-12-14T12:30:00Z", EXIT), calendar, morning));
        var afternoon = assertInstanceOf(EntryAccepted.class,
                decide(punch("2026-12-14T12:30:00Z", ENTRY), calendar, morning));
        assertEquals(Optional.of(morning.punch().eventId()), afternoon.missingExitFor());

        var closed = assertInstanceOf(ExitAccepted.class, decide(punch("2026-12-14T16:00:00Z", EXIT), calendar, afternoon));
        assertEquals(afternoon.punch().eventId(), closed.entryId());
    }

    @Test
    void evaluatesTheLatestDatedExceptionBeforeTheWeeklySchedule() {
        var base = calendar(DATE, DATE, daytime("08:00", "16:00"));
        var dayOff = exception(base, 1, ScheduleException.Kind.DAY_OFF, List.of());
        var off = new AssignmentCalendar(base.assignment(), List.of(dayOff));
        assertReason(Reason.OUTSIDE_WORKING_HOURS, decide(punch("2026-12-14T08:00:00Z", ENTRY), off, null));

        var replacement = exception(base, 2, ScheduleException.Kind.REPLACEMENT, List.of(daytime("10:00", "14:00")));
        var changed = new AssignmentCalendar(base.assignment(), List.of(dayOff, replacement));
        assertReason(Reason.OUTSIDE_WORKING_HOURS, decide(punch("2026-12-14T08:00:00Z", ENTRY), changed, null));
        var entry = entry(punch("2026-12-14T10:00:00Z", ENTRY), changed);
        assertEquals(Optional.of(replacement.id()), entry.period().exceptionId());
        assertEquals(Instant.parse("2026-12-14T14:00:00Z"), entry.period().times().end());
    }

    private EntryAccepted entry(CapturedPunch punch, AssignmentCalendar calendar) {
        return assertInstanceOf(EntryAccepted.class, decide(punch, calendar, null));
    }

    private PunchDecision decide(CapturedPunch punch, AssignmentCalendar calendar, Accepted last) {
        return evaluate.evaluate(punch, List.of(calendar), Optional.ofNullable(last));
    }

    private static void assertReason(Reason expected, PunchDecision decision) {
        assertEquals(expected, assertInstanceOf(Rejected.class, decision).reason());
    }

    private static WorkPeriod daytime(String start, String end) {
        return WorkPeriod.sameDay(LocalTime.parse(start), LocalTime.parse(end));
    }

    private static AssignmentCalendar calendar(LocalDate from, LocalDate to, WorkPeriod... times) {
        var schedule = new WorkSchedule("Hotel schedule", CANARY, Set.of(DayOfWeek.values()), List.of(times));
        var version = new ScheduleVersion(UUID.randomUUID(), 2, schedule, Instant.EPOCH);
        return new AssignmentCalendar(new ScheduleAssignment(UUID.randomUUID(), EMPLOYEE, HOTEL, version,
                new AssignmentPeriod(from, to), Instant.EPOCH), List.of());
    }

    private static ScheduleException exception(AssignmentCalendar calendar, int revision, ScheduleException.Kind kind,
                                               List<WorkPeriod> periods) {
        return new ScheduleException(UUID.randomUUID(), calendar.assignment().id(), revision,
                new ScheduleException.Change(DATE, kind, periods), "attendance-admin", Instant.EPOCH);
    }

    private static CapturedPunch punch(String timestamp, TrackingType type) {
        return punch(timestamp, type, HOTEL);
    }

    private static CapturedPunch punch(String timestamp, TrackingType type, String building) {
        return new CapturedPunch(UUID.randomUUID(), "lobby-01",
                new TrackingEvent(Instant.parse(timestamp), EMPLOYEE, building, type));
    }
}
