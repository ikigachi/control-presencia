package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.archive.application.domain.model.ArchivedPunch;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static java.nio.file.StandardOpenOption.APPEND;
import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;

class JsonlPunchReaderTest {
    @TempDir
    Path root;

    @Test
    void mergesEntriesAndExitsByStoredSequenceAcrossMissingDaysAndMonths() throws IOException {
        var store = JsonlPunchStore.open(root);
        var firstEntry = punch("2026-10-31T23:59:00Z", ENTRY);
        var firstExit = punch("2026-11-01T04:30:00Z", EXIT);
        var secondEntry = punch("2026-10-31T09:00:00Z", ENTRY);
        var secondExit = punch("2026-11-05T05:30:00Z", EXIT);
        for (CapturedPunch captured : List.of(firstEntry, firstExit, secondEntry, secondExit))
            store.save(captured);

        var reader = new JsonlPunchReader(root);
        var expected = List.of(new ArchivedPunch(firstEntry, 1), new ArchivedPunch(firstExit, 2),
                new ArchivedPunch(secondEntry, 3), new ArchivedPunch(secondExit, 4));
        assertEquals(expected, reader.readAll());
        assertEquals(expected, reader.readAll());
    }

    @Test
    void readsOnlyCompleteJsonlRecordsAndLeavesArchiveFilesUntouched() throws IOException {
        var captured = punch("2026-11-05T05:30:00Z", EXIT);
        JsonlPunchStore.open(root).save(captured);
        Path dailyFile = root.resolve("out/202611/05.jsonl");
        Files.writeString(dailyFile, "{\"incomplete", APPEND);
        Path fragment = Files.writeString(dailyFile.resolveSibling("old.partial"), "{\"preserved");
        Path legacy = Files.writeString(root.resolve("legacy.log"), "employee-001;hotel-001;2026-11-05T05:30:00Z;EXIT\n");
        var files = List.of(dailyFile, fragment, legacy);
        var original = new ArrayList<byte[]>();
        for (Path file : files)
            original.add(Files.readAllBytes(file));

        assertEquals(List.of(new ArchivedPunch(captured, 1)), new JsonlPunchReader(root).readAll());
        for (int i = 0; i < files.size(); i++)
            assertArrayEquals(original.get(i), Files.readAllBytes(files.get(i)));
        try (var allFiles = Files.walk(root)) {
            assertEquals(3, allFiles.filter(Files::isRegularFile).count());
        }
    }

    @Test
    void reportsTheFileAndLineForCorruptCompleteRecords() throws IOException {
        JsonlPunchStore.open(root).save(punch("2026-10-31T09:00:00Z", ENTRY));
        Path file = root.resolve("in/202610/31.jsonl");
        Files.writeString(file, "{broken}\n", APPEND);

        IOException error = assertThrows(IOException.class, () -> new JsonlPunchReader(root).readAll());
        assertTrue(error.getMessage().contains(file.toString()));
        assertTrue(error.getMessage().contains("at line 2"));
    }

    @Test
    void reportsAMissingSequenceInsteadOfReturningAnIncompleteHistory() throws IOException {
        var captured = punch("2026-10-31T09:00:00Z", ENTRY);
        Path directory = Files.createDirectories(root.resolve("in/202610"));
        Files.writeString(directory.resolve("31.jsonl"), PunchJson.encodeStored(captured, 2) + "\n");

        IOException error = assertThrows(IOException.class, () -> new JsonlPunchReader(root).readAll());
        assertTrue(error.getMessage().contains("Missing punch sequence"));
    }

    @Test
    void returnsAnEmptyHistoryWithoutCreatingAnAbsentDirectory() throws IOException {
        Path absent = root.resolve("empty");
        assertEquals(List.of(), new JsonlPunchReader(absent).readAll());
        assertFalse(Files.exists(absent));
    }

    private static CapturedPunch punch(String timestamp, TrackingType type) {
        var event = new TrackingEvent(Instant.parse(timestamp), "employee-001", "hotel-001", type);
        return new CapturedPunch(UUID.randomUUID(), "lobby-01", event);
    }
}
