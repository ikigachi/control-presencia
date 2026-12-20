package software.ulpgc.attendance.decision.application.ports.output;

import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.domain.model.PunchDecision;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

public interface PunchDecisionRepository {
    Optional<LocatedPunch> checkpoint() throws IOException;

    boolean recordNext(LocatedPunch punch, Evaluation evaluation) throws IOException;

    @FunctionalInterface
    interface Evaluation {
        PunchDecision decide(List<AssignmentCalendar> calendars, Optional<PunchDecision.Accepted> lastAccepted);
    }
}
