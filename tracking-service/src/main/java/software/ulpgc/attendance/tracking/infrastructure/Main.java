package software.ulpgc.attendance.tracking.infrastructure;

import software.ulpgc.attendance.tracking.application.ports.input.DeviceReader;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase.PresenceRejectedException;
import software.ulpgc.attendance.tracking.infrastructure.adapters.input.SimulatedTrackingEventParser;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.ActiveMqEventPublisher;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.ConsoleEventPublisher;
import software.ulpgc.attendance.directory.infrastructure.HttpRegistrationLookup;
import software.ulpgc.attendance.directory.infrastructure.HttpRegistrationLookup.Directory;
import software.ulpgc.attendance.tracking.infrastructure.configuration.TrackingConfiguration;

import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Function;

public class Main {
    public static void main(String[] args) {
        int status = run(args, System.out, System.err, Clock.systemUTC(), System::getenv);
        if (status != 0)
            System.exit(status);
    }

    static int run(String[] args, PrintStream output, PrintStream errors, Clock clock,
                   Function<String, String> environment) {
        if (args.length != 2) {
            errors.println("Usage: Main <configuration.json> <employee-id;in|out>");
            return 1;
        }

        try {
            TrackingConfiguration configuration = TrackingConfiguration.load(Path.of(args[0]));
            EventPublisher publisher = publisher(configuration.broker(), output, environment);
            try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
                var employees = new HttpRegistrationLookup(http, Directory.EMPLOYEES, configuration.employeeServiceUrl(),
                        environment.apply("TRACKING_EMPLOYEE_API_TOKEN"), "TRACKING_EMPLOYEE_API_TOKEN");
                var buildings = new HttpRegistrationLookup(http, Directory.BUILDINGS, configuration.buildingServiceUrl(),
                        environment.apply("TRACKING_BUILDING_API_TOKEN"), "TRACKING_BUILDING_API_TOKEN");
                DeviceReader simulatedDevice = () -> args[1];
                var parser = new SimulatedTrackingEventParser(configuration.building(), configuration.source(), clock);
                var punch = new RegisterPresenceUseCase(simulatedDevice, parser, employees, buildings, publisher).execute();
                if (configuration.broker() != null)
                    output.println("Queued punch " + punch.eventId());
            }
            return 0;
        } catch (PresenceRejectedException e) {
            errors.println("Tracking event rejected: " + e.getMessage());
            return 1;
        } catch (IOException | IllegalArgumentException e) {
            errors.println("Tracking simulation failed: " + e.getMessage());
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            errors.println("Tracking simulation interrupted");
            return 1;
        }
    }

    private static EventPublisher publisher(TrackingConfiguration.Broker broker, PrintStream output,
                                            Function<String, String> environment) {
        if (broker == null)
            return new ConsoleEventPublisher(output);
        return new ActiveMqEventPublisher(broker.url(), broker.queue(),
                requireCredential(environment, "ACTIVEMQ_CONNECTION_USER"),
                requireCredential(environment, "ACTIVEMQ_CONNECTION_PASSWORD"));
    }

    private static String requireCredential(Function<String, String> environment, String name) {
        String value = environment.apply(name);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Environment variable " + name + " is required for ActiveMQ");
        return value;
    }
}
