package software.ulpgc.attendance.decision.application.usecases;

import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.decision.application.ports.output.PunchDecisionRepository;

import java.io.IOException;
import java.util.List;

public final class ImportArchivedPunches {
    private final ArchiveSource source;
    private final PunchDecisionRepository decisions;
    private final EvaluatePunch evaluator;

    public ImportArchivedPunches(ArchiveSource source, PunchDecisionRepository decisions, EvaluatePunch evaluator) {
        this.source = source;
        this.decisions = decisions;
        this.evaluator = evaluator;
    }

    public int importAvailable() throws IOException {
        List<LocatedPunch> records = source.readContiguousPrefix();
        int first = nextRecord(records);
        int imported = 0;
        for (LocatedPunch record : records.subList(first, records.size())) {
            if (decisions.recordNext(record, (calendars, lastAccepted) ->
                    evaluator.evaluate(record.record().punch(), calendars, lastAccepted)))
                imported++;
        }
        return imported;
    }

    private int nextRecord(List<LocatedPunch> records) throws IOException {
        var saved = decisions.checkpoint();
        if (saved.isEmpty())
            return 0;
        LocatedPunch checkpoint = saved.get();
        if (checkpoint.sequence() > records.size() || !checkpoint.equals(records.get((int) checkpoint.sequence() - 1)))
            throw new IOException("The archive does not match the saved punch at sequence " + checkpoint.sequence());
        return (int) checkpoint.sequence();
    }

    @FunctionalInterface
    public interface ArchiveSource {
        List<LocatedPunch> readContiguousPrefix() throws IOException;
    }
}
