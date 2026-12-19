package software.ulpgc.attendance.tracking.application.usecases;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.tracking.application.ports.input.DeviceReader;
import software.ulpgc.attendance.tracking.application.ports.input.TrackingEventParser;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.tracking.application.ports.output.RegistrationLookup;

import java.io.IOException;
import java.util.Objects;

public class RegisterPresenceUseCase {
    private final DeviceReader reader;
    private final TrackingEventParser parser;
    private final EventPublisher publisher;
    private final RegistrationLookup employees;
    private final RegistrationLookup buildings;

    public RegisterPresenceUseCase(DeviceReader reader, TrackingEventParser parser,
                                   RegistrationLookup employees, RegistrationLookup buildings, EventPublisher publisher) {
        this.reader = Objects.requireNonNull(reader);
        this.parser = Objects.requireNonNull(parser);
        this.employees = Objects.requireNonNull(employees);
        this.buildings = Objects.requireNonNull(buildings);
        this.publisher = Objects.requireNonNull(publisher);
    }

    public CapturedPunch execute() throws IOException, InterruptedException {
        String input = reader.read();
        CapturedPunch punch = Objects.requireNonNull(parser.parse(input), "Parsed punch is required");
        TrackingEvent event = punch.event();
        requireActive(employees.findStatus(event.employee()), "Employee", event.employee());
        requireActive(buildings.findStatus(event.building()), "Building", event.building());
        publisher.publish(punch);
        return punch;
    }

    private static void requireActive(RegistrationLookup.Status status, String label, String id) {
        switch (status) {
            case ACTIVE -> { }
            case INACTIVE -> throw new PresenceRejectedException(label + " is inactive: " + id);
            case NOT_FOUND -> throw new PresenceRejectedException(label + " not found: " + id);
        }
    }

    public static final class PresenceRejectedException extends RuntimeException {
        private PresenceRejectedException(String message) {
            super(message);
        }
    }
}
