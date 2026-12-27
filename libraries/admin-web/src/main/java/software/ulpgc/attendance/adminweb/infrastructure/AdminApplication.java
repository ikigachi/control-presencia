package software.ulpgc.attendance.adminweb.infrastructure;

import software.ulpgc.attendance.adminweb.infrastructure.adapters.input.AdminServer;
import software.ulpgc.attendance.adminweb.infrastructure.adapters.output.HttpDirectoryClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;

public class AdminApplication {
    public static int run(AdminDirectory directory, String[] args) {
        try {
            start(directory, AdminConfiguration.load(directory, args, System::getenv));
            return 0;
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not start " + directory.singular() + " administration: " + e.getMessage());
            return 1;
        }
    }

    private static void start(AdminDirectory directory, AdminConfiguration configuration) throws IOException {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        AdminServer admin = null;
        try {
            var client = new HttpDirectoryClient(directory, http, configuration.serviceUrl(), configuration.apiToken());
            String host = System.getenv().getOrDefault("ATTENDANCE_BIND_HOST", "127.0.0.1");
            admin = new AdminServer(directory, client, configuration.webPassword(), host, configuration.port());
            admin.start();
            AdminServer runningServer = admin;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(runningServer, http)));
            System.out.println(directory.title() + " administration: http://127.0.0.1:" + admin.port() + "/");
        } catch (IOException | RuntimeException e) {
            stop(admin, http);
            throw e;
        }
    }

    private static void stop(AdminServer admin, HttpClient http) {
        try {
            if (admin != null)
                admin.close();
        } finally {
            http.shutdownNow();
        }
    }
}
