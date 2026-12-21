package software.ulpgc.attendance.web.infrastructure;

import software.ulpgc.attendance.web.infrastructure.adapters.input.AttendanceWebServer;
import software.ulpgc.attendance.web.infrastructure.adapters.output.HttpScheduleClient;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

public final class Main {
    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: attendance-web <attendance-service-url> <port>");
            System.exit(1);
        }
        try {
            start(URI.create(args[0]), Integer.parseInt(args[1]));
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not start attendance web: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void start(URI serviceUrl, int port) throws IOException {
        if (port < 1 || port > 65535)
            throw new IllegalArgumentException("Port must be between 1 and 65535");
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        try {
            var schedules = new HttpScheduleClient(http, serviceUrl, System.getenv("ATTENDANCE_ADMIN_TOKEN"));
            var server = new AttendanceWebServer(schedules, System.getenv("ATTENDANCE_ADMIN_WEB_PASSWORD"), port);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                http.close();
            }));
            server.start();
            System.out.printf("Attendance web is listening on http://127.0.0.1:%d/schedules%n", server.port());
        } catch (IOException | RuntimeException e) {
            http.close();
            throw e;
        }
    }
}
