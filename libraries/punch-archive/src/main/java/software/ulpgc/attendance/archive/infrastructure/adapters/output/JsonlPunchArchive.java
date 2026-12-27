package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.application.domain.model.LocatedPunch;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchFile.Tail;

import java.io.File;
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
import java.util.TreeMap;
import java.util.UUID;

final class JsonlPunchArchive {
    private static final Instant FIRST_PARTITION = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant END_OF_PARTITIONS = Instant.parse("+10000-01-01T00:00:00Z");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuuMM", Locale.ROOT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd", Locale.ROOT);

    private final Path root;

    JsonlPunchArchive(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    Snapshot scanComplete() throws IOException {
        Snapshot snapshot = scan();
        if (snapshot.contiguousPrefix().size() != snapshot.records().size())
            throw new IOException("Missing punch sequence in " + root);
        return snapshot;
    }

    Snapshot scan() throws IOException {
        if (Files.notExists(root))
            return new Snapshot(List.of(), Map.of());
        if (!Files.isDirectory(root))
            throw new IOException("Expected a data lake directory at " + root);

        var records = new TreeMap<Long, LocatedPunch>();
        var eventIds = new HashSet<UUID>();
        Map<Path, Tail> interruptedFiles = new HashMap<>();
        for (Path file : dailyFiles()) {
            String relative = root.relativize(file).toString().replace(File.separatorChar, '/');
            var contents = JsonlPunchFile.read(file);
            long previousSequence = 0;
            int line = 0;
            for (ArchivedPunch record : contents.records()) {
                line++;
                long sequence = record.sequence();
                if (!belongsTo(file, record.punch().event()) || sequence <= previousSequence
                        || records.putIfAbsent(sequence, new LocatedPunch(record, relative, line)) != null
                        || !eventIds.add(record.punch().eventId()))
                    throw new IOException("Invalid partition, sequence or event id in " + file + " at line " + line);
                previousSequence = sequence;
            }
            if (contents.tail().bytes().length > 0)
                interruptedFiles.put(file, contents.tail());
        }
        return new Snapshot(List.copyOf(records.values()), Map.copyOf(interruptedFiles));
    }

    private boolean belongsTo(Path file, TrackingEvent event) {
        try {
            return file.equals(dailyFile(event));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private List<Path> dailyFiles() throws IOException {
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

    Path dailyFile(TrackingEvent event) {
        if (event.ts().isBefore(FIRST_PARTITION) || !event.ts().isBefore(END_OF_PARTITIONS))
            throw new IllegalArgumentException("Punch date must have a four-digit year");
        LocalDate date = LocalDate.ofInstant(event.ts(), ZoneOffset.UTC);
        String type = event.type() == TrackingType.ENTRY ? "in" : "out";
        return root.resolve(type).resolve(date.format(MONTH)).resolve(date.format(DAY) + ".jsonl");
    }

    record Snapshot(List<LocatedPunch> records, Map<Path, Tail> interruptedFiles) {
        List<LocatedPunch> contiguousPrefix() {
            int count = 0;
            while (count < records.size() && records.get(count).sequence() == count + 1L)
                count++;
            return records.subList(0, count);
        }
    }
}
