package software.ulpgc.attendance.archive.infrastructure.adapters.output;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import static java.nio.file.StandardOpenOption.APPEND;
import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.application.domain.model.TrackingType.ENTRY;
import static software.ulpgc.attendance.application.domain.model.TrackingType.EXIT;

class JsonlPunchStoreTest {
    @TempDir
    Path root;

    @Test
    void appendsUtf8RecordsToTheUtcDayAndTypePartitions() throws IOException {
        var store = JsonlPunchStore.open(root);
        var entry = entryAt("2026-10-31T23:58:00Z");
        var exit = new CapturedPunch(UUID.randomUUID(), "recepción",
                new TrackingEvent(Instant.parse("2026-11-01T01:00:00+01:00"), "employee-001", "hotel-001", EXIT));
        var secondEntry = entryAt("2026-10-31T23:59:00Z");
        store.save(entry);
        store.save(exit);
        store.save(secondEntry);

        var entries = Files.readAllLines(root.resolve("in/202610/31.jsonl"), StandardCharsets.UTF_8);
        assertEquals(2, entries.size());
        var first = json(entries.getFirst());
        assertEquals(7, first.size());
        assertEquals(entry.eventId().toString(), first.get("eventId").getAsString());
        assertEquals("recepción", first.get("source").getAsString());
        assertEquals("employee-001", first.get("employee").getAsString());
        assertEquals("hotel-001", first.get("building").getAsString());
        assertEquals("2026-10-31T23:58:00Z", first.get("ts").getAsString());
        assertEquals("in", first.get("type").getAsString());
        assertEquals(1, first.get("storedSequence").getAsLong());
        assertEquals(3, json(entries.getLast()).get("storedSequence").getAsLong());

        var storedExit = json(Files.readString(root.resolve("out/202611/01.jsonl"), StandardCharsets.UTF_8));
        assertEquals("out", storedExit.get("type").getAsString());
        assertEquals("2026-11-01T00:00:00Z", storedExit.get("ts").getAsString());
        assertEquals(2, storedExit.get("storedSequence").getAsLong());
    }

    @Test
    void deduplicatesAcrossRestartsAndRejectsAnIdReusedForDifferentData() throws IOException {
        var punch = entryAt("2026-10-31T23:58:00Z");
        var store = JsonlPunchStore.open(root);
        store.save(punch);
        store.save(punch);
        var reopened = JsonlPunchStore.open(root);
        reopened.save(punch);
        var conflicting = new CapturedPunch(punch.eventId(), "different-device", punch.event());
        assertThrows(IllegalArgumentException.class, () -> reopened.save(conflicting));
        assertEquals(1, Files.readAllLines(root.resolve("in/202610/31.jsonl")).size());

        reopened.save(entryAt("2026-11-01T00:05:00Z"));
        assertEquals(2, json(Files.readString(root.resolve("in/202611/01.jsonl"))).get("storedSequence").getAsLong());
    }

    @Test
    void preservesAnInterruptedTailBeforeAppendingAgain() throws IOException {
        var first = entryAt("2026-10-31T23:58:00Z");
        JsonlPunchStore.open(root).save(first);
        Path dailyFile = root.resolve("in/202610/31.jsonl");
        String fragment = "{\"source\":\"recepción";
        Files.writeString(dailyFile, fragment, StandardCharsets.UTF_8, APPEND);

        var reopened = JsonlPunchStore.open(root);
        reopened.save(first);
        reopened.save(entryAt("2026-10-31T23:59:00Z"));

        try (var files = Files.list(dailyFile.getParent())) {
            var fragments = files.filter(path -> path.toString().endsWith(".partial")).toList();
            assertEquals(1, fragments.size());
            assertEquals(fragment, Files.readString(fragments.getFirst(), StandardCharsets.UTF_8));
        }
        var lines = Files.readAllLines(dailyFile, StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertEquals(2, json(lines.getLast()).get("storedSequence").getAsLong());
        assertDoesNotThrow(() -> JsonlPunchStore.open(root));
    }

    @Test
    void refusesToOpenAnArchiveWithACompleteCorruptLine() throws IOException {
        JsonlPunchStore.open(root).save(entryAt("2026-10-31T23:58:00Z"));
        Path dailyFile = root.resolve("in/202610/31.jsonl");
        Files.writeString(dailyFile, "{broken}\n", StandardCharsets.UTF_8, APPEND);
        byte[] before = Files.readAllBytes(dailyFile);

        IOException error = assertThrows(IOException.class, () -> JsonlPunchStore.open(root));
        assertTrue(error.getMessage().contains("at line 2"));
        assertArrayEquals(before, Files.readAllBytes(dailyFile));
    }

    @Test
    void reportsAnUnavailableDestinationAndRecoversWithoutSkippingASequence() throws IOException {
        var punch = entryAt("2026-10-31T23:58:00Z");
        var store = JsonlPunchStore.open(root);
        Path dailyFile = Files.createDirectories(root.resolve("in/202610/31.jsonl"));
        assertThrows(IOException.class, () -> store.save(punch));
        Files.delete(dailyFile);
        assertThrows(IOException.class, () -> store.save(punch));

        JsonlPunchStore.open(root).save(punch);
        assertEquals(1, json(Files.readString(dailyFile)).get("storedSequence").getAsLong());
    }

    private static CapturedPunch entryAt(String timestamp) {
        return new CapturedPunch(UUID.randomUUID(), "recepción",
                new TrackingEvent(Instant.parse(timestamp), "employee-001", "hotel-001", ENTRY));
    }

    private static JsonObject json(String line) {
        return JsonParser.parseString(line).getAsJsonObject();
    }
}
