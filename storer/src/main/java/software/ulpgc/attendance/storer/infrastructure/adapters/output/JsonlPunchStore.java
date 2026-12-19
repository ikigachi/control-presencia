package software.ulpgc.attendance.storer.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.storer.application.ports.output.CapturedPunchStore;
import software.ulpgc.attendance.storer.infrastructure.adapters.output.JsonlPunchFile.Contents;
import software.ulpgc.attendance.storer.infrastructure.json.PunchJson;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class JsonlPunchStore implements CapturedPunchStore {
    private static final Instant FIRST_PARTITION = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant END_OF_PARTITIONS = Instant.parse("+10000-01-01T00:00:00Z");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuuMM", Locale.ROOT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd", Locale.ROOT);

    private final Path root;
    private final Map<UUID, CapturedPunch> archived = new HashMap<>();
    private long lastSequence;
    private boolean requiresReopen;

    private JsonlPunchStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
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
        Path file = dailyFile(punch.event());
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
        if (Files.notExists(root))
            return;
        if (!Files.isDirectory(root))
            throw new IOException("Expected a data lake directory at " + root);
        Set<Long> sequences = new HashSet<>();
        Map<Path, Contents> interruptedFiles = new HashMap<>();
        for (Path file : archiveFiles()) {
            Contents contents = JsonlPunchFile.read(file);
            long previousSequence = 0;
            for (var record : contents.records()) {
                CapturedPunch punch = record.punch();
                long sequence = record.sequence();
                if (!belongsTo(file, punch.event()) || sequence <= previousSequence || !sequences.add(sequence)
                        || archived.putIfAbsent(punch.eventId(), punch) != null)
                    throw new IOException("Invalid partition, sequence or event id in " + file + " at sequence " + sequence);
                previousSequence = sequence;
                lastSequence = Math.max(lastSequence, sequence);
            }
            if (contents.tail().length > 0)
                interruptedFiles.put(file, contents);
        }
        if (sequences.size() != lastSequence)
            throw new IOException("Missing punch sequence in " + root);
        for (var interrupted : interruptedFiles.entrySet())
            JsonlPunchFile.preserveAndTruncateTail(interrupted.getKey(), interrupted.getValue());
    }

    private boolean belongsTo(Path file, TrackingEvent event) throws IOException {
        try {
            return file.equals(dailyFile(event));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid punch date in " + file, e);
        }
    }

    private List<Path> archiveFiles() throws IOException {
        try (var files = Files.find(root, 3, (path, attributes) -> attributes.isRegularFile())) {
            return files.filter(this::isDailyFile).toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private boolean isDailyFile(Path file) {
        Path relative = root.relativize(file);
        if (relative.getNameCount() != 3)
            return false;
        String type = relative.getName(0).toString();
        return ("in".equals(type) || "out".equals(type))
                && relative.getName(1).toString().matches("[0-9]{6}")
                && relative.getName(2).toString().matches("[0-9]{2}\\.jsonl");
    }

    private Path dailyFile(TrackingEvent event) {
        if (event.ts().isBefore(FIRST_PARTITION) || !event.ts().isBefore(END_OF_PARTITIONS))
            throw new IllegalArgumentException("Punch date must have a four-digit year");
        LocalDate date = LocalDate.ofInstant(event.ts(), ZoneOffset.UTC);
        String type = event.type() == TrackingType.ENTRY ? "in" : "out";
        return root.resolve(type).resolve(date.format(MONTH)).resolve(date.format(DAY) + ".jsonl");
    }
}
