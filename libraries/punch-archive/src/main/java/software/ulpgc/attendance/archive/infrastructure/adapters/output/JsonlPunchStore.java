package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.archive.application.ports.output.CapturedPunchStore;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class JsonlPunchStore implements CapturedPunchStore {
    private final JsonlPunchArchive archive;
    private final Map<UUID, CapturedPunch> archived = new HashMap<>();
    private long lastSequence;
    private boolean requiresReopen;

    private JsonlPunchStore(Path root) {
        archive = new JsonlPunchArchive(root);
    }

    public static JsonlPunchStore open(Path root) throws IOException {
        var store = new JsonlPunchStore(root);
        store.recoverArchive();
        return store;
    }

    @Override
    public synchronized void save(CapturedPunch punch) throws IOException {
        if (requiresReopen)
            throw new IOException("Reopen the punch store after a failed append");
        CapturedPunch original = archived.get(punch.eventId());
        if (original != null) {
            if (!original.equals(punch))
                throw new IllegalArgumentException("Conflicting punch for event id " + punch.eventId());
            return;
        }
        Path file = archive.dailyFile(punch.event());
        long sequence = lastSequence + 1;
        String json = PunchJson.encodeStored(punch, sequence);
        try {
            JsonlPunchFile.append(file, json);
        } catch (IOException e) {
            requiresReopen = true;
            throw e;
        }
        archived.put(punch.eventId(), punch);
        lastSequence = sequence;
    }

    private void recoverArchive() throws IOException {
        var snapshot = archive.scanComplete();
        for (var interrupted : snapshot.interruptedFiles().entrySet())
            JsonlPunchFile.preserveAndTruncateTail(interrupted.getKey(), interrupted.getValue());
        for (var located : snapshot.records()) {
            archived.put(located.record().punch().eventId(), located.record().punch());
            lastSequence = located.sequence();
        }
    }
}
