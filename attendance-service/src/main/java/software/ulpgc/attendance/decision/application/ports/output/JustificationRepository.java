package software.ulpgc.attendance.decision.application.ports.output;

import software.ulpgc.attendance.decision.application.domain.model.IncidenceId;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceJustification;

import java.io.IOException;
import java.util.List;

public interface JustificationRepository {
    IncidenceJustification save(IncidenceJustification attempt, FindingCheck check) throws IOException;

    List<IncidenceJustification> list(IncidenceId incidence) throws IOException;

    @FunctionalInterface
    interface FindingCheck {
        void verify() throws IOException;
    }
}
