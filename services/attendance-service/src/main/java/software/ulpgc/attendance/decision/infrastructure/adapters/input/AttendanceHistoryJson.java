package software.ulpgc.attendance.decision.infrastructure.adapters.input;

import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.Incidence;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.PeriodAttendance;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceId;

import java.util.List;
import java.util.UUID;

final class AttendanceHistoryJson {
    static Day response(DailyAttendance summary) {
        var assignment = summary.assignment();
        return new Day(assignment.employee(), assignment.building(), summary.workDate().toString(),
                assignment.id(), assignment.schedule().id(), assignment.schedule().version(), summary.exceptionId().orElse(null),
                summary.expected().toMinutes(), summary.worked().toMinutes(), summary.deviationMinutes(),
                summary.provisional(), summary.periods().stream().map(AttendanceHistoryJson::period).toList());
    }

    private static Period period(PeriodAttendance attendance) {
        var times = attendance.planned().times();
        var incidences = attendance.incidences();
        return new Period(times.start().toString(), times.end().toString(), attendance.status().name(),
                attendance.entry().map(punch -> new Punch(punch.punch().eventId(), punch.punch().event().ts().toString())).orElse(null),
                attendance.exit().map(punch -> new Punch(punch.punch().eventId(), punch.punch().event().ts().toString())).orElse(null),
                attendance.lateBy().toMinutes(), attendance.leftEarlyBy().toMinutes(), incidences,
                incidences.stream().map(kind -> new Finding(IncidenceId.of(attendance, kind).toString(), kind)).toList());
    }

    record Day(String employee, String building, String workDate, UUID assignmentId, UUID scheduleId,
               int scheduleVersion, UUID exceptionId, long expectedMinutes, long workedMinutes,
               long deviationMinutes, boolean provisional, List<Period> periods) {
    }

    private record Period(String startsAt, String endsAt, String status, Punch entry, Punch exit,
                          long lateMinutes, long earlyMinutes, List<Incidence> incidences, List<Finding> incidenceRefs) {
    }

    private record Finding(String id, Incidence kind) {
    }

    private record Punch(UUID eventId, String occurredAt) {
    }
}
