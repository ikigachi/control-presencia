package software.ulpgc.attendance.tracking.application.usecases;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.application.domain.model.TrackingEvent;
import software.ulpgc.attendance.application.domain.model.TrackingType;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.tracking.application.ports.output.RegistrationLookup.Status;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase.PresenceRejectedException;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.tracking.application.ports.output.RegistrationLookup.Status.ACTIVE;

class RegisterPresenceUseCaseTest {
    private static final UUID EVENT_ID = UUID.fromString("4ca59dc6-7c76-488d-b1ef-a3424ba75eb5");

    @Test
    void publishesTheParsedEventAfterCheckingBothIdentifiers() throws Exception {
        TrackingEvent event = new TrackingEvent(Instant.parse("2026-11-05T09:00:00Z"),
                "employee-001", "hotel-001", TrackingType.ENTRY);
        var punch = new CapturedPunch(EVENT_ID, "lobby-01", event);
        List<CapturedPunch> published = new ArrayList<>();
        RegisterPresenceUseCase useCase = new RegisterPresenceUseCase(
                () -> "employee-001",
                input -> {
                    assertEquals("employee-001", input);
                    return punch;
                },
                id -> { assertEquals(event.employee(), id); return ACTIVE; },
                id -> { assertEquals(event.building(), id); return ACTIVE; },
                published::add);

        useCase.execute();

        assertEquals(1, published.size());
        assertSame(punch, published.getFirst());
    }

    @Test
    void doesNotPublishRejectedInput() {
        List<CapturedPunch> published = new ArrayList<>();
        RegisterPresenceUseCase useCase = new RegisterPresenceUseCase(
                () -> "invalid",
                input -> { throw new IllegalArgumentException("Invalid device input"); },
                id -> { throw new AssertionError("Employee lookup must not run after a parse failure"); },
                id -> { throw new AssertionError("Building lookup must not run after a parse failure"); },
                published::add);

        assertThrows(IllegalArgumentException.class, useCase::execute);
        assertTrue(published.isEmpty());
    }

    @Test
    void doesNotPublishWhenDeviceReadingFails() {
        List<CapturedPunch> published = new ArrayList<>();
        RegisterPresenceUseCase useCase = new RegisterPresenceUseCase(
                () -> { throw new IOException("Device unavailable"); },
                input -> { throw new AssertionError("Parser must not run after a read failure"); },
                id -> ACTIVE, id -> ACTIVE,
                published::add);

        assertThrows(IOException.class, useCase::execute);
        assertTrue(published.isEmpty());
    }

    @Test
    void reportsPublicationFailure() {
        TrackingEvent event = new TrackingEvent(Instant.parse("2026-11-05T09:00:00Z"),
                "employee-001", "hotel-001", TrackingType.ENTRY);
        EventPublisher publisher = value -> { throw new IOException("Publisher unavailable"); };
        var punch = new CapturedPunch(EVENT_ID, "lobby-01", event);
        RegisterPresenceUseCase useCase = new RegisterPresenceUseCase(
                () -> "employee-001", input -> punch, id -> ACTIVE, id -> ACTIVE, publisher);

        IOException error = assertThrows(IOException.class, useCase::execute);
        assertEquals("Publisher unavailable", error.getMessage());
    }

    @ParameterizedTest
    @CsvSource({
            "NOT_FOUND, ACTIVE, Employee not found: employee-001",
            "INACTIVE, ACTIVE, Employee is inactive: employee-001",
            "ACTIVE, NOT_FOUND, Building not found: hotel-001",
            "ACTIVE, INACTIVE, Building is inactive: hotel-001"
    })
    void rejectsMissingOrInactiveRegistrations(Status employee, Status building, String message) {
        var event = new TrackingEvent(Instant.EPOCH, "employee-001", "hotel-001", TrackingType.EXIT);
        var punch = new CapturedPunch(EVENT_ID, "lobby-01", event);
        var useCase = new RegisterPresenceUseCase(() -> "employee-001", input -> punch,
                id -> employee, id -> {
                    assertEquals(ACTIVE, employee, "Only an active employee should reach the building lookup");
                    return building;
                }, published -> fail("Rejected event was published"));

        assertEquals(message, assertThrows(PresenceRejectedException.class, useCase::execute).getMessage());
    }
}
