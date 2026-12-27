package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.decision.application.domain.model.AssignedPeriod;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.PeriodAttendance;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.Status;
import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.ports.output.WorkdayReader;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;
import software.ulpgc.attendance.schedule.application.domain.model.ScheduleException;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.stream.Collectors.groupingBy;

public final class SummarizeWorkday {
    private final WorkdayReader source;
    private final Clock clock;

    public SummarizeWorkday(WorkdayReader source, Clock clock) {
        this.source = source;
        this.clock = clock;
    }

    public List<DailyAttendance> summarize(LocalDate date) throws IOException {
        return summarize(HistoryQuery.builder().between(date, date).build());
    }

    public List<DailyAttendance> summarize(HistoryQuery query) throws IOException {
        var workday = source.read(query);
        Instant now = clock.instant();
        var punches = pair(workday.punchesInStorageOrder(), now);
        var employees = workday.calendars().stream().collect(groupingBy(calendar -> calendar.assignment().employee()));
        var summaries = new ArrayList<DailyAttendance>();
        for (var calendar : workday.calendars()) {
            var assignment = calendar.assignment();
            if (!assignment.period().overlaps(query.dates()))
                continue;
            var employeeCalendar = new EffectiveCalendar(assignment.employee(), employees.get(assignment.employee()));
            LocalDate first = assignment.period().from().isAfter(query.dates().from())
                    ? assignment.period().from() : query.dates().from();
            LocalDate last = assignment.period().to().isBefore(query.dates().to())
                    ? assignment.period().to() : query.dates().to();
            for (var date = first; !date.isAfter(last); date = date.plusDays(1)) {
                var summary = summarize(calendar, employeeCalendar, date, now, punches);
                if (!query.incidentsOnly() || summary.periods().stream().anyMatch(period -> !period.incidences().isEmpty()))
                    summaries.add(summary);
            }
        }
        if (!punches.isEmpty())
            throw new IOException("An accepted punch refers to a period missing from the workday calendar");
        return summaries.stream().sorted(Comparator.comparing(DailyAttendance::workDate)
                .thenComparing(summary -> summary.assignment().employee())).toList();
    }

    private static DailyAttendance summarize(AssignmentCalendar calendar, EffectiveCalendar employeeCalendar,
                                             LocalDate date, Instant now, Map<AssignedPeriod, PunchPair> punches) {
        var periods = calendar.periodsStartingOn(date).stream()
                .map(times -> AssignedPeriod.of(calendar, date, times))
                .map(period -> summarizePeriod(period, punches.remove(period), employeeCalendar, now))
                .toList();
        return new DailyAttendance(calendar.assignment(), date, calendar.exceptionOn(date).map(ScheduleException::id), periods);
    }

    private static PeriodAttendance summarizePeriod(AssignedPeriod period, PunchPair pair,
                                                    EffectiveCalendar calendar, Instant now) {
        if (pair == null) {
            return new PeriodAttendance(period, Optional.empty(), Optional.empty(), statusWithoutEntry(period, now));
        }
        if (pair.exit().isPresent())
            return new PeriodAttendance(period, Optional.of(pair.entry()), pair.exit(), Status.CLOSED);
        Status status = statusWithoutExit(period, calendar, now);
        return new PeriodAttendance(period, Optional.of(pair.entry()), Optional.empty(), status);
    }

    private static Status statusWithoutEntry(AssignedPeriod period, Instant now) {
        if (now.isBefore(period.times().start()))
            return Status.UPCOMING;
        return now.isBefore(period.times().end()) ? Status.AWAITING_ENTRY : Status.ABSENT;
    }

    private static Status statusWithoutExit(AssignedPeriod period, EffectiveCalendar calendar, Instant now) {
        if (now.isBefore(period.times().end()))
            return Status.OPEN;
        return calendar.exitWindowExpired(period, now) ? Status.MISSING_EXIT : Status.PENDING_EXIT;
    }

    private static Map<AssignedPeriod, PunchPair> pair(List<Accepted> decisions, Instant now) throws IOException {
        var pairs = new HashMap<AssignedPeriod, PunchPair>();
        for (Accepted decision : decisions) {
            if (decision.punch().event().ts().isAfter(now))
                continue;
            switch (decision) {
                case EntryAccepted entry -> {
                    if (pairs.putIfAbsent(entry.period(), new PunchPair(entry, Optional.empty())) != null)
                        throw new IOException("Multiple accepted entries for one scheduled period");
                }
                case ExitAccepted exit -> {
                    var pair = pairs.get(exit.period());
                    if (pair == null || !pair.matches(exit))
                        throw new IOException("An accepted exit does not match an open entry");
                    pairs.put(exit.period(), new PunchPair(pair.entry(), Optional.of(exit)));
                }
            }
        }
        return pairs;
    }

    private record PunchPair(EntryAccepted entry, Optional<ExitAccepted> exit) {
        boolean matches(ExitAccepted candidate) {
            return exit.isEmpty() && entry.punch().eventId().equals(candidate.entryId())
                    && entry.punch().event().employee().equals(candidate.punch().event().employee())
                    && candidate.punch().event().ts().isAfter(entry.punch().event().ts());
        }
    }
}
