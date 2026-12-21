package software.ulpgc.attendance.tracking.application.usecases;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.application.ports.output.RegistrationLookup;

import java.io.IOException;
import java.util.Objects;

public final class RegisterPresenceUseCase {
    private final EventPublisher publisher;
    private final RegistrationLookup employees;
    private final RegistrationLookup buildings;

    public RegisterPresenceUseCase(RegistrationLookup employees, RegistrationLookup buildings, EventPublisher publisher) {
        this.employees = Objects.requireNonNull(employees);
        this.buildings = Objects.requireNonNull(buildings);
        this.publisher = Objects.requireNonNull(publisher);
    }

    public CapturedPunch execute(CapturedPunch punch) throws IOException, InterruptedException {
        validateRegistrations(punch);
        publish(punch);
        return punch;
    }

    void validateRegistrations(CapturedPunch punch) throws IOException, InterruptedException {
        TrackingEvent event = punch.event();
        requireActive(employees.findStatus(event.employee()), "Employee", event.employee());
        requireActive(buildings.findStatus(event.building()), "Building", event.building());
    }

    void publish(CapturedPunch punch) throws IOException {
        publisher.publish(punch);
    }

    private static void requireActive(RegistrationLookup.Status status, String label, String id) {
        switch (status) {
            case ACTIVE -> { }
            case INACTIVE -> throw new PresenceRejectedException(status, label + " is inactive: " + id);
            case NOT_FOUND -> throw new PresenceRejectedException(status, label + " not found: " + id);
        }
    }

    public static final class PresenceRejectedException extends RuntimeException {
        private final RegistrationLookup.Status status;

        private PresenceRejectedException(RegistrationLookup.Status status, String message) {
            super(message);
            this.status = status;
        }

        public RegistrationLookup.Status status() {
            return status;
        }
    }
}
