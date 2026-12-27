package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.decision.application.usecases.ImportArchivedPunches;

import java.io.IOException;
import java.time.DateTimeException;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class PunchImportWorker implements AutoCloseable {
    private final ImportArchivedPunches importer;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("attendance-import").factory());
    private String previousFailure;

    PunchImportWorker(ImportArchivedPunches importer) {
        this.importer = importer;
    }

    void start() {
        executor.scheduleWithFixedDelay(this::scan, 0, 2, TimeUnit.SECONDS);
    }

    private void scan() {
        try {
            int imported = importer.importAvailable();
            if (imported > 0)
                System.out.println("Recorded punch decisions: " + imported);
            previousFailure = null;
        } catch (IOException | DateTimeException | IllegalArgumentException e) {
            if (!Objects.equals(previousFailure, e.getMessage())) {
                System.err.println("Could not import punches: " + e.getMessage());
                previousFailure = e.getMessage();
            }
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(6, TimeUnit.SECONDS))
                executor.shutdownNow();
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
