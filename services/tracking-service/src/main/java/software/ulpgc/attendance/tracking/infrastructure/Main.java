package software.ulpgc.attendance.tracking.infrastructure;

import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase;
import software.ulpgc.attendance.tracking.application.usecases.RegisterPresenceUseCase.PresenceRejectedException;
import software.ulpgc.attendance.tracking.application.usecases.SubmitWebPunch;
import software.ulpgc.attendance.tracking.infrastructure.adapters.input.SimulatedTrackingEventParser;
import software.ulpgc.attendance.tracking.infrastructure.adapters.input.TrackingHttpApi;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.ActiveMqEventPublisher;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.ConsoleEventPublisher;
import software.ulpgc.attendance.tracking.infrastructure.adapters.output.SqlitePunchSubmissions;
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
        if (args.length > 0 && "serve".equals(args[0]))
            return serve(args, errors, clock, environment);
        if (args.length != 2) {
            errors.println("""
                    Usage: tracking-service <configuration.json> <employee-id;in|out>
                           tracking-service serve <port> <configuration.json> [submissions.sqlite]""");
            return 1;
        }

        try {
            TrackingConfiguration configuration = TrackingConfiguration.load(Path.of(args[0]));
            EventPublisher publisher = publisher(configuration.broker(), output, environment);
            try (var http = directoryClient()) {
                var parser = new SimulatedTrackingEventParser(configuration.building(), configuration.source(), clock);
                var punch = registration(configuration, publisher, http, environment).execute(parser.parse(args[1]));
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

    private static int serve(String[] args, PrintStream errors, Clock clock, Function<String, String> environment) {
        if (args.length != 3 && args.length != 4) {
            errors.println("Usage: tracking-service serve <port> <configuration.json> [submissions.sqlite]");
            return 1;
        }
        try {
            int port = Integer.parseInt(args[1]);
            if (port < 1 || port > 65535)
                throw new IllegalArgumentException("Port must be between 1 and 65535");
            var configuration = TrackingConfiguration.load(Path.of(args[2]));
            if (configuration.broker() == null)
                throw new IllegalArgumentException("HTTP punch submissions require an ActiveMQ broker configuration");
            EventPublisher publisher = brokerPublisher(configuration.broker(), environment);
            Path database = Path.of(args.length == 4 ? args[3] : "services/tracking-service/data/submissions.sqlite");
            var http = directoryClient();
            try {
                var registration = registration(configuration, publisher, http, environment);
                var submissions = new SubmitWebPunch(registration, SqlitePunchSubmissions.open(database));
                var api = new TrackingHttpApi(submissions, clock, configuration.building(), configuration.source(),
                        environment.apply("TRACKING_SUBMISSION_TOKEN"));
                String host = environment.apply("ATTENDANCE_BIND_HOST");
                api.createServer(config -> config.events.serverStopped(http::close))
                        .start(host == null ? "127.0.0.1" : host, port);
            } catch (IOException | RuntimeException e) {
                http.close();
                throw e;
            }
            return 0;
        } catch (IOException | RuntimeException e) {
            errors.println("Tracking HTTP service failed: " + e.getMessage());
            return 1;
        }
    }

    private static HttpClient directoryClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    private static RegisterPresenceUseCase registration(TrackingConfiguration configuration, EventPublisher publisher,
                                                        HttpClient http, Function<String, String> environment) {
        var employees = new HttpRegistrationLookup(http, Directory.EMPLOYEES, configuration.employeeServiceUrl(),
                environment.apply("TRACKING_EMPLOYEE_API_TOKEN"), "TRACKING_EMPLOYEE_API_TOKEN");
        var buildings = new HttpRegistrationLookup(http, Directory.BUILDINGS, configuration.buildingServiceUrl(),
                environment.apply("TRACKING_BUILDING_API_TOKEN"), "TRACKING_BUILDING_API_TOKEN");
        return new RegisterPresenceUseCase(employees, buildings, publisher);
    }

    private static EventPublisher publisher(TrackingConfiguration.Broker broker, PrintStream output,
                                            Function<String, String> environment) {
        if (broker == null)
            return new ConsoleEventPublisher(output);
        return brokerPublisher(broker, environment);
    }

    private static EventPublisher brokerPublisher(TrackingConfiguration.Broker broker, Function<String, String> environment) {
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
