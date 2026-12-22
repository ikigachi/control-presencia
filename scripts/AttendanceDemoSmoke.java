import com.google.gson.JsonParser;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;
import software.ulpgc.attendance.decision.application.usecases.EvaluatePunch;
import software.ulpgc.attendance.decision.application.usecases.ImportArchivedPunches;
import software.ulpgc.attendance.decision.application.usecases.SummarizeWorkday;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.ScheduleDatabase;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqlitePunchDecisions;
import software.ulpgc.attendance.schedule.infrastructure.adapters.output.SqliteWorkdayReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static software.ulpgc.attendance.schedule.infrastructure.HotelSchedules.ZONE;

public final class AttendanceDemoSmoke {
    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory(Files.createDirectories(Path.of("target")), "hotel-demo-smoke-");
        verifyHistorical(root);
        verifyLive(root);
        System.out.println("Hotel demo fixtures verified.");
    }

    private static void verifyHistorical(Path root) throws Exception {
        var directory = root.resolve("historical");
        var replay = root.resolve("replay");
        generate("historical", directory, 0);
        generate("historical", replay, 0);
        generate("live", directory, 1);
        var archive = new JsonlPunchReader(directory.resolve("datalake"));
        var records = archive.readContiguousPrefix();
        require(records.size() == 8, "Historical archive is missing punches");
        require(records.equals(new JsonlPunchReader(replay.resolve("datalake")).readContiguousPrefix()),
                "Historical punches changed between runs");

        var databasePath = directory.resolve("schedules.sqlite");
        var database = ScheduleDatabase.open(databasePath);
        var clock = Clock.fixed(Instant.parse("2026-12-16T00:00:00Z"), ZoneOffset.UTC);
        var importer = new ImportArchivedPunches(archive::readContiguousPrefix,
                new SqlitePunchDecisions(database, clock), new EvaluatePunch());
        require(importer.importAvailable() == 8, "Importer did not process all historical punches");
        require(importer.importAvailable() == 0, "Historical punches were reprocessed");

        var history = new SummarizeWorkday(new SqliteWorkdayReader(databasePath), clock);
        var date = LocalDate.of(2026, 12, 14);
        var days = history.summarize(date);
        var totals = days.stream().map(day -> List.of(day.expected().toMinutes(),
                day.worked().toMinutes(), day.deviationMinutes())).toList();
        require(totals.equals(List.of(List.of(480L, 465L, -15L), List.of(480L, 465L, -15L), List.of(480L, 480L, 0L))),
                "Unexpected historical totals: " + totals);
        require(days.get(0).periods().getFirst().lateBy().toMinutes() == 15, "Missing late arrival");
        require(days.get(1).periods().getLast().leftEarlyBy().toMinutes() == 15, "Missing early departure");
        require(history.summarize(date.plusDays(1)).isEmpty(), "Overnight work was carried into the next workday");
    }

    private static void verifyLive(Path root) throws Exception {
        var directory = root.resolve("live");
        var firstDate = LocalDate.now(ZONE);
        generate("live", directory, 0);
        var clock = Clock.system(ZONE);
        var history = new SummarizeWorkday(new SqliteWorkdayReader(directory.resolve("schedules.sqlite")), clock);
        require(history.summarize(firstDate).size() == 3 && history.summarize(LocalDate.now(clock)).size() == 3,
                "Live data is missing today's assignments");
        require(new JsonlPunchReader(directory.resolve("datalake")).readContiguousPrefix().isEmpty(),
                "Live data already contains punches");
        var tracking = JsonParser.parseString(Files.readString(directory.resolve("tracking.json"))).getAsJsonObject();
        var storer = JsonParser.parseString(Files.readString(directory.resolve("storer.json"))).getAsJsonObject();
        var queue = storer.get("queue").getAsString();
        require(queue.startsWith("attendance.demo.") && queue.equals(tracking.getAsJsonObject("broker").get("queue").getAsString()),
                "Tracking and storer must use the dedicated demo queue");
        require(Path.of(storer.get("dataLakeRoot").getAsString()).equals(directory.resolve("datalake").toAbsolutePath()),
                "Storer must write to the demo lake");
    }

    private static void generate(String mode, Path directory, int expectedExit) throws IOException, InterruptedException {
        var process = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                "--enable-native-access=ALL-UNNAMED", "-cp",
                System.getProperty("java.class.path"), "scripts/AttendanceDemo.java", mode, directory.toString())
                .redirectErrorStream(true).start();
        try (var output = process.getInputStream()) {
            String message = new String(output.readAllBytes(), UTF_8);
            require(process.waitFor() == expectedExit, message);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition)
            throw new IllegalStateException(message);
    }
}
