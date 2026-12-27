package software.ulpgc.attendance.decision.infrastructure.adapters.input;

import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.decision.application.domain.model.AttendancePresence;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.EntryAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.ExitAccepted;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Rejected;
import software.ulpgc.attendance.decision.application.ports.output.AttendanceStatusReader.SavedDecision;

import java.time.LocalDate;
import java.util.UUID;

final class AttendanceStatusJson {
    static Result decision(SavedDecision saved) {
        var decision = saved.decision();
        var event = decision.punch().event();
        return new Result(decision.punch().eventId(), decision instanceof Accepted ? "accepted" : "rejected",
                decision instanceof Rejected rejected ? rejected.reason().name() : null,
                event.employee(), event.building(), event.type() == TrackingType.ENTRY ? "in" : "out",
                event.ts().toString(), saved.decidedAt().toString(),
                decision instanceof Accepted accepted ? accepted.period().workDate().toString() : null,
                decision instanceof ExitAccepted exit ? exit.entryId() : null,
                decision instanceof EntryAccepted entry ? entry.missingExitFor().orElse(null) : null,
                decision instanceof EntryAccepted entry && entry.lateArrival(),
                decision instanceof ExitAccepted exit && exit.earlyDeparture());
    }

    static Presence presence(AttendancePresence result) {
        return new Presence(result.employee(), result.state(), result.workDate().map(LocalDate::toString).orElse(null),
                result.building().orElse(null), result.calculatedAt().toString());
    }

    record Result(UUID eventId, String status, String reason, String employee, String building, String type,
                  String occurredAt, String decidedAt, String workDate, UUID entryId, UUID missingExitFor,
                  boolean lateArrival, boolean earlyDeparture) {
    }

    record Presence(String employee, AttendancePresence.State state, String workDate, String building, String calculatedAt) {
    }
}
