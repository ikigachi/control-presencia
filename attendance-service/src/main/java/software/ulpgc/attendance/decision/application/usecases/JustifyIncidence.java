package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceId;
import software.ulpgc.attendance.decision.application.domain.model.IncidenceJustification;
import software.ulpgc.attendance.decision.application.ports.output.JustificationRepository;
import software.ulpgc.attendance.schedule.application.ports.output.AssignmentRepository;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public final class JustifyIncidence {
    private final AssignmentRepository assignments;
    private final SummarizeWorkday summaries;
    private final JustificationRepository justifications;
    private final Clock clock;

    public JustifyIncidence(AssignmentRepository assignments, SummarizeWorkday summaries,
                            JustificationRepository justifications, Clock clock) {
        this.assignments = assignments;
        this.summaries = summaries;
        this.justifications = justifications;
        this.clock = clock;
    }

    public IncidenceJustification record(IncidenceId incidence, UUID request, String reason, String actor) throws IOException {
        var attempt = new IncidenceJustification(request, incidence, reason, actor, clock.instant());
        var recorded = justifications.save(attempt, () -> requireFinding(incidence));
        if (!recorded.matches(attempt))
            throw new JustificationConflict();
        return recorded;
    }

    public List<IncidenceJustification> history(IncidenceId incidence) throws IOException {
        var history = justifications.list(incidence);
        if (history.isEmpty())
            requireFinding(incidence);
        return history;
    }

    private void requireFinding(IncidenceId incidence) throws IOException {
        var assignment = assignments.find(incidence.assignment()).orElseThrow(IncidenceNotFound::new);
        var query = HistoryQuery.builder().forEmployee(assignment.employee()).between(incidence.date(), incidence.date()).build();
        boolean found = summaries.summarize(query).stream().flatMap(day -> day.periods().stream())
                .anyMatch(period -> period.incidences().contains(incidence.kind())
                        && incidence.equals(IncidenceId.of(period, incidence.kind())));
        if (!found)
            throw new IncidenceNotFound();
    }

    public static final class IncidenceNotFound extends RuntimeException {
        private IncidenceNotFound() {
            super("Incidence not found");
        }
    }

    public static final class JustificationConflict extends RuntimeException {
        private JustificationConflict() {
            super("The request id already belongs to a different justification");
        }
    }
}
