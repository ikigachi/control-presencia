import com.google.gson.Gson;
import com.google.gson.JsonParser;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

class AttendancePipelineSmoke implements AutoCloseable {
    private static final Gson JSON = new Gson();
    private static final String EMPLOYEE = "employee-smoke";
    private static final String BUILDING = "hotel-smoke";
    private static final String SOURCE = "lobby-smoke";
    private static final String QUEUE = "attendance.smoke";

    private final Path work;
    private final Path lake;
    private final String project = "attendance-smoke-" + UUID.randomUUID();
    private final String apiToken = UUID.randomUUID().toString();
    private final Map<String, String> environment = Map.of(
            "ATTENDANCE_ADMIN_TOKEN", apiToken,
            "TRACKING_EMPLOYEE_API_TOKEN", apiToken,
            "TRACKING_BUILDING_API_TOKEN", apiToken,
            "TRACKING_SUBMISSION_TOKEN", apiToken,
            "ACTIVEMQ_CONNECTION_USER", "attendance",
            "ACTIVEMQ_CONNECTION_PASSWORD", randomPassword(),
            "ACTIVEMQ_WEB_USER", "attendanceconsole",
            "ACTIVEMQ_WEB_PASSWORD", randomPassword(),
            "ACTIVEMQ_HOST_PORT", "0");
    private final List<Process> children = new ArrayList<>();

    AttendancePipelineSmoke(Path work) {
        this.work = work;
        this.lake = work.resolve("datalake");
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory(Files.createDirectories(Path.of("target")), "pipeline-").toAbsolutePath();
        System.out.println("Pipeline verification logs and data: " + work);
        try (var smoke = new AttendancePipelineSmoke(work)) {
            smoke.verify();
        }
    }

    private void verify() throws Exception {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            run(compose("up", "-d", "--wait", "--wait-timeout", "60", "broker"), 150).requireSuccess();
            URI employee = startDirectory(http, "employee-service", "employees", EMPLOYEE);
            URI building = startDirectory(http, "building-service", "buildings", BUILDING);
            Path tracking = trackingConfiguration("tracking.json", employee, building, brokerUrl());
            UUID entry = capture(tracking, "in");
            UUID exit = capture(tracking, "out");
            var rejected = run(javaCommand("tracking-service", tracking.toString(), "unknown-employee;in"), 20);
            require(rejected.status() == 1 && rejected.output().contains("Employee not found")
                    && !rejected.output().contains("Queued punch"), "Unknown employee must be rejected");
            System.out.println("Tracking published entry and exit and rejected the unknown employee");

            run(compose("up", "-d", "--wait", "--wait-timeout", "60", "--force-recreate", "broker"), 100).requireSuccess();
            String recreatedBroker = brokerUrl();
            Path storer = configuration("storer.json", Map.of(
                    "brokerUrl", recreatedBroker, "queue", QUEUE, "dataLakeRoot", lake.toString()));
            var first = startStorer(storer, "storer-first.log");
            var reader = new JsonlPunchReader(lake);
            await(first, "two archived punches", () -> reader.readAll().size() == 2);
            String firstRead = checkArchive(entry, exit);
            stop(first.process());

            UUID webPunch = UUID.randomUUID();
            Path webTracking = trackingConfiguration("tracking-web.json", employee, building, recreatedBroker);
            var trackingService = startTracking(http, webTracking, "tracking-first.log");
            requireQueued(submit(http, trackingService.endpoint(), webPunch, "in"), webPunch);
            require(firstRead.equals(checkArchive(entry, exit)), "A stopped storer changed the archive");
            stop(trackingService.process());
            var restarted = startTracking(http, webTracking, "tracking-restart.log");
            requireQueued(submit(http, restarted.endpoint(), webPunch, "in"), webPunch);
            require(submit(http, restarted.endpoint(), webPunch, "out").statusCode() == 409,
                    "A changed web submission must conflict after restart");

            var second = startStorer(storer, "storer-restart.log");
            await(second, "the archived web punch", () -> reader.readAll().size() == 3);
            String finalRead = checkArchive(entry, exit, webPunch);
            require(finalRead.lines().limit(2).toList().equals(firstRead.lines().toList()),
                    "History changed after reopening the storer");
            require(second.process().isAlive(), "The storer stopped after restart");
            System.out.println("CLI punches survived broker replacement and the web punch was archived once after both restarts");
        }
    }

    @Override
    public void close() throws Exception {
        for (Process child : children)
            stop(child);
        run(compose("down", "--volumes"), 60).requireSuccess();
    }

    private URI startDirectory(HttpClient http, String module, String resource, String id) throws Exception {
        URI base = localAddress();
        URI endpoint = base.resolve("/api/" + resource);
        var service = start(javaCommand(module, Integer.toString(base.getPort()), work.resolve(resource + ".json").toString()),
                work.resolve(module + ".log"));
        await(service, module, () -> send(http, request(endpoint).GET().build()).statusCode() == 200);
        var response = send(http, request(endpoint).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(Map.of("id", id, "name", "Smoke Test Record"))))
                .build());
        require(response.statusCode() == 201, "Registration failed for " + resource + ": HTTP " + response.statusCode());
        return base;
    }

    private static URI localAddress() throws IOException {
        try (var socket = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort());
        }
    }

    private HttpRequest.Builder request(URI target) {
        return HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + apiToken);
    }

    private static HttpResponse<Void> send(HttpClient http, HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.discarding());
    }

    private String brokerUrl() throws Exception {
        String address = run(compose("port", "broker", "61616"), 20).requireSuccess().strip();
        require(address.startsWith("127.0.0.1:"), "Expected a local broker port, got " + address);
        return "tcp://" + address;
    }

    private UUID capture(Path config, String type) throws Exception {
        return run(javaCommand("tracking-service", config.toString(), EMPLOYEE + ";" + type), 20)
                .requireSuccess().lines().filter(line -> line.startsWith("Queued punch "))
                .findFirst().map(line -> UUID.fromString(line.substring("Queued punch ".length())))
                .orElseThrow(() -> new IOException("Tracking did not confirm the " + type + " punch"));
    }

    private RunningTracking startTracking(HttpClient http, Path config, String logName) throws Exception {
        URI base = localAddress();
        URI endpoint = base.resolve("/api/punches");
        var service = start(javaCommand("tracking-service", "serve", Integer.toString(base.getPort()),
                config.toString(), work.resolve("web-submissions.sqlite").toString()), work.resolve(logName));
        await(service, "tracking HTTP", () -> send(http, HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(2))
                .POST(HttpRequest.BodyPublishers.noBody()).build()).statusCode() == 401);
        return new RunningTracking(service.process(), endpoint);
    }

    private HttpResponse<String> submit(HttpClient http, URI endpoint, UUID id, String type) throws Exception {
        var request = request(endpoint).timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(Map.of("eventId", id, "employee", EMPLOYEE, "type", type))))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void requireQueued(HttpResponse<String> response, UUID id) throws IOException {
        require(response.statusCode() == 202, "Expected HTTP 202 from tracking, got " + response.statusCode());
        var result = JsonParser.parseString(response.body()).getAsJsonObject();
        require(id.toString().equals(result.get("eventId").getAsString())
                && "queued".equals(result.get("status").getAsString()), "Unexpected tracking submission response");
    }

    private RunningService startStorer(Path config, String logName) throws Exception {
        var storer = start(javaCommand("storer", config.toString()), work.resolve(logName));
        await(storer, "storer", () -> Files.readString(storer.log()).contains("Consuming punches from " + QUEUE));
        return storer;
    }

    private String checkArchive(UUID entry, UUID exit, UUID... web) throws Exception {
        String output = run(javaCommand("storer", "--read", lake.toString()), 20).requireSuccess();
        List<String> lines = output.lines().toList();
        require(lines.size() == 2 + web.length, "Unexpected number of archived punches: " + lines.size());
        checkRecord(lines.get(0), entry, "in", 1);
        checkRecord(lines.get(1), exit, "out", 2);
        for (int i = 0; i < web.length; i++)
            checkRecord(lines.get(2 + i), web[i], "in", 3 + i);
        return output;
    }

    private static void checkRecord(String line, UUID id, String type, int sequence) {
        var record = JsonParser.parseString(line).getAsJsonObject();
        require(id.toString().equals(record.get("eventId").getAsString())
                        && type.equals(record.get("type").getAsString())
                        && EMPLOYEE.equals(record.get("employee").getAsString())
                        && BUILDING.equals(record.get("building").getAsString())
                        && SOURCE.equals(record.get("source").getAsString())
                        && sequence == record.get("storedSequence").getAsInt(),
                "Unexpected archived punch at sequence " + sequence);
    }

    private Path configuration(String name, Map<String, ?> values) throws IOException {
        return Files.writeString(work.resolve(name), JSON.toJson(values));
    }

    private Path trackingConfiguration(String name, URI employee, URI building, String broker) throws IOException {
        return configuration(name, Map.of("building", BUILDING, "source", SOURCE, "employeeServiceUrl", employee,
                "buildingServiceUrl", building, "broker", Map.of("url", broker, "queue", QUEUE)));
    }

    private List<String> compose(String... args) {
        var command = new ArrayList<>(List.of("docker", "compose", "--project-name", project,
                "--file", "compose.yaml", "--env-file", ".env.example"));
        command.addAll(List.of(args));
        return command;
    }

    private static List<String> javaCommand(String module, String... args) {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-jar", module + "/target/" + module + "-1.0-SNAPSHOT-app.jar"));
        command.addAll(List.of(args));
        return command;
    }

    private RunningService start(List<String> command, Path log) throws IOException {
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().putAll(environment);
        var process = builder.start();
        children.add(process);
        return new RunningService(process, log);
    }

    private CommandResult run(List<String> command, int timeoutSeconds) throws Exception {
        var job = start(command, Files.createTempFile(work, "command-", ".log"));
        if (!job.process().waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            stop(job.process());
            throw new IOException("Command timed out. See " + job.log());
        }
        return new CommandResult(job.process().exitValue(), Files.readString(job.log()), job.log());
    }

    private static void await(RunningService service, String description, Readiness readiness) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        IOException lastFailure = null;
        while (service.process().isAlive() && System.nanoTime() < deadline) {
            try {
                if (readiness.isReady())
                    return;
            } catch (IOException notReady) {
                lastFailure = notReady;
            }
            Thread.sleep(100);
        }
        throw new IOException("Timed out or stopped while waiting for " + description + ". See " + service.log(), lastFailure);
    }

    private static void stop(Process process) throws InterruptedException {
        if (!process.isAlive())
            return;
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS))
            process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
    }

    private static String randomPassword() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static void require(boolean condition, String error) {
        if (!condition)
            throw new IllegalStateException(error);
    }

    private record RunningService(Process process, Path log) {
    }

    private record RunningTracking(Process process, URI endpoint) {
    }

    private record CommandResult(int status, String output, Path log) {
        String requireSuccess() throws IOException {
            if (status != 0)
                throw new IOException("Command failed with status " + status + ". See " + log + "\n" + output);
            return output;
        }
    }

    @FunctionalInterface
    private interface Readiness {
        boolean isReady() throws IOException, InterruptedException;
    }
}
