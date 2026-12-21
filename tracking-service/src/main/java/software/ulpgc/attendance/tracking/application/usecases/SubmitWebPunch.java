package software.ulpgc.attendance.tracking.application.usecases;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.tracking.application.ports.output.PunchSubmissions;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SubmitWebPunch {
    private final RegisterPresenceUseCase registration;
    private final PunchSubmissions submissions;
    private final ConcurrentHashMap<UUID, SubmissionLock> locks = new ConcurrentHashMap<>();

    public SubmitWebPunch(RegisterPresenceUseCase registration, PunchSubmissions submissions) {
        this.registration = registration;
        this.submissions = submissions;
    }

    public void submit(CapturedPunch punch) throws IOException, InterruptedException {
        UUID id = punch.eventId();
        var lock = locks.compute(id, (key, existing) -> {
            var value = existing == null ? new SubmissionLock() : existing;
            value.requests++;
            return value;
        });
        try {
            synchronized (lock) {
                submitOnce(punch);
            }
        } finally {
            locks.computeIfPresent(id, (key, existing) -> --existing.requests == 0 ? null : existing);
        }
    }

    private void submitOnce(CapturedPunch punch) throws IOException, InterruptedException {
        var saved = submissions.find(punch.eventId()).orElse(null);
        if (saved == null) {
            registration.validateRegistrations(punch);
            saved = submissions.saveIfMissing(punch);
        }
        if (!sameSubmission(saved.punch(), punch))
            throw new ConflictingEventException();
        if (saved.queued())
            return;
        try {
            registration.publish(saved.punch());
            submissions.confirmQueued(punch.eventId());
        } catch (IOException e) {
            throw new DeliveryUnconfirmedException(e);
        }
    }

    private static boolean sameSubmission(CapturedPunch saved, CapturedPunch request) {
        return saved.source().equals(request.source())
                && saved.event().employee().equals(request.event().employee())
                && saved.event().building().equals(request.event().building())
                && saved.event().type() == request.event().type();
    }

    private static final class SubmissionLock {
        private int requests;
    }

    public static final class ConflictingEventException extends RuntimeException {
        private ConflictingEventException() {
            super("This event id already belongs to a different punch");
        }
    }

    public static final class DeliveryUnconfirmedException extends IOException {
        private DeliveryUnconfirmedException(IOException cause) {
            super("Delivery was not confirmed. Retry with the same event id", cause);
        }
    }
}
