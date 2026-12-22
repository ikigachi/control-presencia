# Hotel Staff Attendance Control

Individual Software Engineering II extraordinary project for hotel staff attendance.
The target covers continuous administration hours, split restaurant hours and
reception shifts, including overnight work.

## Current implementation

The Maven modules share an event model. Tracking validates CLI and HTTP punches
through the employee and building APIs. The CLI can print JSON, and both capture
methods can send punches to ActiveMQ. Both directory APIs and their web
administration apps are available locally.
The storer consumes queued punches and writes them to the JSONL data lake.
The attendance service stores weekly hotel schedules, dated employee
assignments, workday exceptions and imported punch decisions in SQLite. It
calculates daily attendance summaries from those records.

| Module | Current contents | Intended responsibility |
| --- | --- | --- |
| `attendance-core` | Validated employee, building and event records; tracking types. | Shared domain types without infrastructure dependencies. |
| `tracking-service` | CLI simulation, protected HTTP submissions, registration lookups and ActiveMQ publication. | Capture, validate and publish attendance events. |
| `employee-service` | Local HTTP API for employee registration, lookup, listing and deactivation. | Employee administration API. |
| `building-service` | Local HTTP API for building registration, lookup, listing and deactivation. | Building administration API. |
| `employee-admin` | Web page for listing, registering and deactivating employees through a Java server. | Protected employee administration application. |
| `building-admin` | Web page for listing, registering and deactivating buildings through a Java server. | Protected building administration application. |
| `admin-web` | Shared HTTP server, API client and web resources for the two administration apps. | Library used by both apps. |
| `storer` | ActiveMQ consumer, daily JSONL punch storage and the legacy text-log adapter. | Consume tracking messages and persist events. |
| `punch-archive` | Shared JSONL reader and writer for daily punch files. | Preserve captured punches and their order. |
| `attendance-service` | Protected schedule and attendance APIs, SQLite calendars and punch decisions, and a daily summary command. | Manage schedules and calculate attendance. |
| `attendance-web` | Protected clock-in and clock-out, schedule, assignment and exception pages. | Give hotel staff a browser interface for attendance workflows. |
| `directory-client` | Shared HTTP adapter for employee and building lookups. | Validate registration status from tracking and attendance. |

`tracking-service` and `storer` both depend on `attendance-core`; neither depends
on the other. Each administration app communicates with its own service
through HTTP. Both apps use the `admin-web` library.

## Build and verification

Requirements: JDK 27 and Maven 3.9.x. All modules inherit the same Java release
from the root `pom.xml`. Set `JAVA_HOME` to the JDK installation and make Maven
available on `PATH`, or configure the equivalent Maven runner in IntelliJ IDEA.

Run from the repository root:

```shell
mvn test
mvn package
```

To verify only the tracking module and its upstream dependencies:

```shell
mvn -pl tracking-service -am test
```

Tests cover incomplete model data, valid event publication, preventing publication
after reading/parsing failures, propagating publication failures, preserving
append-only text storage across reopen, UTC partitioning and filesystem errors.
They also check the complete simulated path for both punch types and reject
invalid configuration, inactive or unknown registrations and lookup failures
without emitting an event. The tests start their own local HTTP servers.

### Continuous integration

GitHub Actions runs `mvn clean verify` on Linux with Temurin 27 for pushes to
`master` and pull requests targeting it. The workflow also validates the Docker
Compose configuration with placeholder credentials and checks the full
attendance pipeline against an isolated ActiveMQ broker.

## Run a simulated punch

Start `employee-service` on port `8081` and `building-service` on port
`8083`. Register an active employee and building. The examples below use
`employee-001` and `hotel-001`.

In IntelliJ IDEA, run `software.ulpgc.attendance.tracking.infrastructure.Main`
using the `tracking-service` module and the repository root as its working
directory. In **Environment variables**, set `TRACKING_EMPLOYEE_API_TOKEN`
to the value of `ATTENDANCE_ADMIN_TOKEN` in the employee service and
`TRACKING_BUILDING_API_TOKEN` to the value of `ATTENDANCE_ADMIN_TOKEN` in the
building service. Set the program arguments to:

```text
tracking-service/configuration.example.json employee-001;in
```

Use `employee-001;out` to simulate a departure. To run from PowerShell, build
from the repository root and use the executable JAR.

```powershell
mvn -pl tracking-service -am package
$env:TRACKING_EMPLOYEE_API_TOKEN = Read-Host 'Token configured in employee-service'
$env:TRACKING_BUILDING_API_TOKEN = Read-Host 'Token configured in building-service'
java -jar tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar tracking-service/configuration.example.json 'employee-001;in'
```

The example JSON defines `building`, `source`, `employeeServiceUrl` and
`buildingServiceUrl`. Copy it to `tracking-service/configuration.local.json`
to use a different building, device or service address, then pass the new path.
Use the building and employee IDs shown in the administration panels. For an
existing configuration, add a nonblank `source` such as `lobby-01`.

The output for a valid punch is one JSON line with the current timestamp.
Unknown or inactive records, invalid input and API failures produce a message
on standard error and exit with status 1 without emitting a punch.

## Backend structure

The employee service uses Javalin to route HTTP requests to `EmployeeApi`.
`EmployeeDirectory` applies the registration and deactivation rules through an
`EmployeeRepository` port. `JsonEmployeeRepository` persists snapshots to a
local file. The application and domain do not depend on Javalin or Gson.

Shared model types are in
`software.ulpgc.attendance.application.domain.model` inside `attendance-core`.
Module-specific application ports/use cases are separated from infrastructure
adapters. The application depends on contracts; filesystem/device/broker details
belong to implementations outside the domain.

The current capture collaboration is:

```text
RegisterPresenceUseCase.execute()
    -> DeviceReader.read()
    -> TrackingEventParser.parse(input)
    -> RegistrationLookup.findStatus(employeeId)
    -> RegistrationLookup.findStatus(buildingId)
    -> EventPublisher.publish(punch)
```

`HttpRegistrationLookup` implements the lookup port for each API. It reads
the current registration status using an authenticated lookup by ID. The use
case publishes only when both registrations are active. Attendance decisions
are the responsibility of `EvaluatePunch` in the attendance service.

## Tracking event contract

```java
public record TrackingEvent(Instant ts, String employee, String building, TrackingType type)
public record CapturedPunch(UUID eventId, String source, TrackingEvent event)
```

- `ts`: event instant, independent of the workstation timezone.
- `employee`: employee identifier, not a complete employee object.
- `building`: building identifier, replacing the earlier `Place` reference.
- `type`: `ENTRY` or `EXIT` in the Java domain.
- `eventId`: UUID assigned once when the simulated device captures a punch.
- `source`: configured identifier of the device at the building.

Constructors reject missing event data and null, empty or blank text identifiers.
Employee and building records also require a nonblank name. These checks do not
prove that an identifier exists in a master service.

The console publisher maps `ENTRY` to `in` and `EXIT` to `out`. Example output:

```json
{"eventId":"4ca59dc6-7c76-488d-b1ef-a3424ba75eb5","source":"lobby-01","ts":"2026-11-05T09:00:00Z","employee":"employee-001","building":"hotel-001","type":"in"}
```

Gson handles JSON in the infrastructure layer. The publisher receives the
captured punch with its ID and timestamp already assigned. Each new command-line
invocation captures a new punch and creates a new UUID. Broker publishing
uses the same JSON fields.

## Run the employee service

Build from the repository root. In PowerShell, set a local development token and
start the executable JAR:

```powershell
mvn -pl employee-service -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Local employee API token'
java -jar employee-service/target/employee-service-1.0-SNAPSHOT-app.jar 8081 employee-service/data/employees.json
```

The arguments select the port and data file. The service binds to
`127.0.0.1`. All employee requests require
`Authorization: Bearer <token>` with the value configured at startup. Keep the
token out of source control and use fictional employee data. Stop the service
with Ctrl+C.

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/employees` | JSON with string fields `id` and `name` | `201` with the new record and a `Location` header |
| `GET /api/employees` | No body | `200` with all records, including inactive employees |
| `GET /api/employees/{id}` | No body | `200` with the requested record |
| `POST /api/employees/{id}/deactivate` | No body | `200` with the inactive record |

Example registration body:

```json
{"id":"employee-001","name":"Test Employee"}
```

Responses include `id`, `name`, `active`, `registeredAt` and
`deactivatedAt`. The timestamps use UTC, and `deactivatedAt` is null for
active employees. Deactivation keeps the record queryable and preserves the
first deactivation timestamp if repeated. An existing identifier cannot be
registered again, even after deactivation.

Errors include `400` for invalid input, `401` for missing or invalid tokens,
`404` for unknown employees, `409` for duplicate IDs, and `500` if a change
cannot be saved. These application errors return a JSON `code` and `message`.

The JSON file is loaded at startup. Changes are written to a temporary file and
replace the previous snapshot atomically; the in-memory state changes only after
a successful write. Loading rejects invalid field types, incomplete records,
duplicate identifiers and deactivation dates before registration without
changing the file. Use one service instance per file on a filesystem that
supports atomic moves. The integration tests exercise the HTTP API and restart
it against the same temporary data file.

## Run employee administration

Start the employee service first. Then open a second PowerShell window in the
repository root and run:

```powershell
mvn -pl employee-admin -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same token used by employee-service'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Password for the web user admin'
java -jar employee-admin/target/employee-admin-1.0-SNAPSHOT-app.jar http://127.0.0.1:8081 8082
```

The arguments are the employee service base URL and the web server port. Open
`http://127.0.0.1:8082/` and sign in as `admin` with the configured web password.
The API bearer token is used only by the Java processes.

In IntelliJ IDEA, run
`software.ulpgc.attendance.employeeadmin.infrastructure.Main` in the
`employee-admin` module. Put `http://127.0.0.1:8081 8082` in **Program
arguments** and set both variables in **Environment variables**.

The page lists active and inactive employees and their registration and
deactivation dates. Fill in **Employee ID** and **Full name** to register an
employee. Use **Deactivate** on an active row to deactivate it while keeping
its record. The search field filters the rows currently displayed.

## Run the building service

Build from the repository root with `mvn -pl building-service -am package`.
In PowerShell, set the local administration token and start the executable JAR:

```powershell
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Local building API token'
java -jar building-service/target/building-service-1.0-SNAPSHOT-app.jar 8083 building-service/data/buildings.json
```

In IntelliJ IDEA, run `software.ulpgc.attendance.building.infrastructure.Main`
in `building-service`. Set the working directory to the repository root, pass
`8083 building-service/data/buildings.json` as the program arguments and set
`ATTENDANCE_ADMIN_TOKEN` in the environment variables.

The service listens on `127.0.0.1` and requires
`Authorization: Bearer <token>` on every request.

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/buildings` | JSON with string fields `id` and `name` | `201` with the record and its `Location` |
| `GET /api/buildings` | No body | `200` with all records, including inactive buildings |
| `GET /api/buildings/{id}` | No body | `200` with the requested record |
| `POST /api/buildings/{id}/deactivate` | No body | `200` with the inactive record |

A building identifies a physical property. For example, send
`{"id":"hotel-001","name":"Test Hotel"}` to register a fictional property.
The ID starts with an ASCII letter or digit and may also contain dots,
underscores and hyphens. Names must be nonblank.

Each record contains `id`, `name`, `active`, `registeredAt` and
`deactivatedAt`. Timestamps are UTC. The deactivation timestamp is null
while the building is active. An inactive building remains available for
historical lookup. Repeated deactivation preserves the first timestamp
and registration never reuses an existing ID.

Errors return JSON with `code` and `message`. The API uses `400` for invalid
input, `401` for missing or invalid tokens, `404` for an unknown building,
`409` for a duplicate ID and `500` for a failed write. The service loads
and atomically replaces a JSON snapshot using one service instance per data
file. A rejected operation leaves the last saved records intact.

Verify the module with `mvn -pl building-service -am test`. The tests cover
registration, lookup, deactivation, reopening the data file, rejected
requests and storage failures.

## Run building administration

Start `building-service` first. Then open a second PowerShell window in
the repository root:

```powershell
mvn -pl building-admin -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same token used by building-service'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Password for the web user admin'
java -jar building-admin/target/building-admin-1.0-SNAPSHOT-app.jar http://127.0.0.1:8083 8084
```

In IntelliJ IDEA, run
`software.ulpgc.attendance.buildingadmin.infrastructure.Main` in
`building-admin`. Set `http://127.0.0.1:8083 8084` as **Program arguments**
and set both variables in **Environment variables**.

Open `http://127.0.0.1:8084/` and sign in as `admin` with the configured web
password. Register a physical property with its building ID and name. The
directory shows active and inactive buildings and supports filtering by name
or ID. Deactivating a building keeps its record in the directory.

## Shared administration code

Each app has its own `Main`, which selects the directory and starts
`AdminApplication`. `AdminServer` handles local web authentication and
request workers. `AdminHandler` routes requests, `AdminForm` decodes forms,
and `AdminController` coordinates operations through `DirectoryClient`.
`HttpDirectoryClient` implements that port and sends the API token from Java.
`AdminPage` renders and escapes the HTML. JavaScript filters displayed rows.

The forms work with JavaScript disabled. Failed registrations retain their
fields for correction, and API errors appear on the page. Run the shared tests
with `mvn -pl admin-web test` to verify both directories, authentication,
rejected form tokens, invalid API responses and escaped user input.

## Existing text storage

`FileEventStore` has moved to `storer`. `EventStore.save(event)` formats and
validates the event through `EventWriter` before opening the file. A root supplied as `new File("store")`
uses the current working directory and writes daily UTC files such as:

```text
store/2026/20261105.log
```

Each record retains the previous semicolon-separated order:

```text
employee-001;hotel-001;2026-11-05T09:00:00Z;ENTRY
```

Folders are created when needed; subsequent saves append a line rather than
truncating the file. The storage operation closes its own file stream. The writer
flushes but leaves the caller-owned stream open.

This adapter preserves the original semicolon-delimited log format. It rejects
semicolons, carriage returns and newlines in employee and building identifiers.
A rejected event does not create or modify a log file.
The adapter does not coordinate concurrent writers or guarantee transactional
or physical disk durability.

## Run the local ActiveMQ broker

Start Docker Desktop with Linux containers. For a fresh checkout, copy
`.env.example` to `.env` from the repository root. Fill both empty password
values with different local passwords. Use letters and digits for the values
because the image inserts them into its configuration on first startup.

```powershell
Copy-Item .env.example .env
```

After editing `.env`, run the broker and check its status.

```powershell
docker compose up -d --wait broker
docker compose ps broker
```

The [ActiveMQ Classic image](https://activemq.apache.org/components/classic/documentation/docker-image)
provides OpenWire on `tcp://127.0.0.1:61616` using the connection credentials.
Compose publishes only OpenWire, bound to loopback. The management console
stays inside the container with its own credentials. The health check verifies
that the OpenWire port is listening. Set `ACTIVEMQ_HOST_PORT` to use another
host port and update the tracking and storer broker URLs accordingly.

Stop the broker with `docker compose stop broker`. The named `broker-data`
volume preserves persistent messages across container replacement. To apply
new credentials, edit `.env` and run
`docker compose up -d --wait --force-recreate broker`.

### Send a punch to ActiveMQ

Copy `tracking-service/configuration.example.json` to
`tracking-service/configuration.local.json` and add a `broker` object.

```json
{
  "building": "hotel-001",
  "source": "lobby-01",
  "employeeServiceUrl": "http://127.0.0.1:8081",
  "buildingServiceUrl": "http://127.0.0.1:8083",
  "broker": {
    "url": "tcp://127.0.0.1:61616",
    "queue": "attendance.punches"
  }
}
```

Start the broker and both directory services. Keep the two tracking API
tokens and set `ACTIVEMQ_CONNECTION_USER` and `ACTIVEMQ_CONNECTION_PASSWORD`
in the tracking run environment. Use the connection values in `.env`.
Docker Compose reads that file for the broker. IntelliJ and a Java process
started from PowerShell need their own environment variables.

```powershell
java -jar tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar tracking-service/configuration.local.json 'employee-001;in'
```

Tracking prints `Queued punch <eventId>` after ActiveMQ confirms the persistent
send. The queue retains the event until a consumer handles it. If the broker
cannot confirm the send, tracking reports the error and exits with status 1.
Running the command again creates a new punch, so it may duplicate a send
whose confirmation was lost.

### Submit a punch over HTTP

Start the employee and building APIs and the ActiveMQ broker. Use the same
tracking configuration with its `broker` section and the same directory and
broker environment variables as the CLI. Set a separate `TRACKING_SUBMISSION_TOKEN`
for the caller of this endpoint.

```powershell
$env:TRACKING_SUBMISSION_TOKEN = Read-Host 'Tracking submission token'
java -jar tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar serve 8085 tracking-service/configuration.local.json
```

In IntelliJ, use `software.ulpgc.attendance.tracking.infrastructure.Main` with
the `tracking-service` module, repository root as the working directory and
`serve 8085 tracking-service/configuration.local.json` as program arguments.
The service listens on loopback. The optional fourth argument changes the
local database from `tracking-service/data/submissions.sqlite`. Keep that
database across restarts so the service can recognize retried events.

Send `POST /api/punches` with the submission token. Generate one UUID per
deliberate action. The service supplies the timestamp, device and building.

```powershell
$token = Read-Host 'Tracking submission token'
$body = @{ eventId = [guid]::NewGuid().ToString(); employee = 'employee-001'; type = 'in' } | ConvertTo-Json
Invoke-RestMethod -Uri 'http://127.0.0.1:8085/api/punches' -Method Post `
  -Headers @{ Authorization = "Bearer $token" } -ContentType 'application/json' -Body $body
```

The confirmation is `202` with the event ID and `status: "queued"`. Query
`GET /api/punches/{eventId}` on the attendance service for the eventual decision.
Retry an interrupted request or a `503 delivery_unconfirmed` using the same
body. A retry preserves the original timestamp. A confirmed retry returns
the same response, and reusing an ID for changed content returns
`409 event_id_conflict`. If ActiveMQ received a send whose confirmation was
lost, the archive stores the retried event only once.

## JSONL data lake

`JsonlPunchStore` accepts a `CapturedPunch` through the `CapturedPunchStore`
port. It appends a UTF-8 object per line under a supplied root, with one file
per event type and UTC day. With `datalake` as the root, examples are
`datalake/in/202611/05.jsonl` and `datalake/out/202611/05.jsonl`.
See the [JSON Lines format](https://jsonlines.org/).

Each object has the same fields as the broker message plus `storedSequence`.
The sequence starts at one and records the order of writes across both
directories. The adapter forces each append to local storage before returning.
Use one writer per data lake. The adapter reads the daily files to rebuild
its index at startup, which suits the size of the coursework dataset.

An identical event ID and payload already stored is treated as a successful
repeat. Reusing the ID with a different payload is rejected. If an append
fails, reopen the store before attempting another save. On reopen, it preserves
an unterminated tail in a neighboring `.partial` file before truncating it.
A malformed complete line stops recovery and reports its file and line.

### Read archived punches

After building the storer, read an existing data lake by passing its root.

```powershell
java -jar storer/target/storer-1.0-SNAPSHOT-app.jar --read datalake
```

The command merges entries and exits in `storedSequence` order and prints
the complete records as JSONL. It runs without a broker connection. Reading
leaves files intact, skips an unterminated final fragment and leaves its repair
to the writer. Corrupt complete records produce a file and line error. If a
scan observes a sequence gap while files are changing, repeat the read.

### Run the storer

Start the local broker and set `ACTIVEMQ_CONNECTION_USER` and
`ACTIVEMQ_CONNECTION_PASSWORD` in the Java run environment to the connection
values from `.env`. From the repository root, build and start the consumer.

```powershell
mvn -pl storer -am package
java -jar storer/target/storer-1.0-SNAPSHOT-app.jar storer/configuration.example.json
```

In IntelliJ, run `software.ulpgc.attendance.storer.infrastructure.Main` with
the `storer` module, the repository root as the working directory and
`storer/configuration.example.json` as the program argument. Use Ctrl+C to stop.

Copy the example to `storer/configuration.local.json` to change `brokerUrl`,
`queue` or `dataLakeRoot`. Set the same queue in tracking and storer. The
data lake root is relative to the working directory unless an absolute path
is supplied. Start a single storer for that directory.

The consumer commits its ActiveMQ session after the append succeeds. If the
connection closes after the append and before the commit, the next delivery
with the same event ID and payload is recognized as already saved.

- If storage fails, the consumer rolls back and reopens the data lake on the
  next attempt. The client allows three redeliveries with a one-second delay.
  ActiveMQ can route an exhausted persistent message to `ActiveMQ.DLQ`.
- If a message has an invalid body, an unsupported message type or a conflicting
  event ID, the consumer forwards it to `<queue>.rejected` and removes the
  intake message in one broker transaction. The original body stays available
  for inspection. See [ActiveMQ redelivery and dead-letter handling](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling).

### Verify the complete pipeline

Start Docker with Linux containers. Build from the repository root and run the
same verification used by GitHub Actions.

```powershell
mvn package
java -cp storer/target/storer-1.0-SNAPSHOT-app.jar scripts/AttendancePipelineSmoke.java
```

The check launches an isolated Compose project on a temporary port, registers
a fictional employee and hotel, queues an entry and an exit, and checks that
an unknown employee is rejected. It replaces the broker container with the
same message volume, starts the storer and reads both archived punches in
order. It submits a third punch through the web server with the storer
stopped and verifies that the decision is pending. It retries the same ID
after restarting tracking, checks that the archive contains one copy, and
verifies that attendance accepts the punch and reports the employee present.
The check removes its
own broker and volume, with diagnostics and JSONL fixtures available under
`target/pipeline-*`.

## Hotel schedules

A `WorkSchedule` defines a time zone, working weekdays and periods. A
`WorkPeriod` stores its local start and end times and whether the end falls
on the following date. The schedule checks for overlap on a working date
and across consecutive working dates.

| Hotel area | Example local periods | Expected time on an ordinary working day |
| --- | --- | ---: |
| Administration | 08:00–16:00 | 8 hours |
| Restaurant | 10:00–14:00 and 18:00–22:00 | 8 hours |
| Reception | 22:00–06:00 next day | 8 hours |

An overnight period belongs to the local date on which it starts. The
schedule resolves local boundaries to instants and sums elapsed durations.
The gap between restaurant periods contributes zero hours. An ambiguous
or nonexistent boundary during a clock change raises an error.
[Java time-zone rules](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/time/zone/ZoneRules.html#getValidOffsets(java.time.LocalDateTime))

Run the schedule examples for a date in the Canary Islands.

```powershell
mvn -pl attendance-service -am package
java -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar 2026-12-14
```

The command prints the scheduled intervals in UTC with their lengths.

### Run the schedule API

Build the attendance service, set `ATTENDANCE_ADMIN_TOKEN` to a local
development token and start the service from the repository root.

```powershell
mvn -pl attendance-service -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host 'Local attendance API token'
java -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar serve 8086 attendance-service/data/schedules.sqlite
```

In IntelliJ, run `software.ulpgc.attendance.schedule.infrastructure.Main` with
the `attendance-service` module, the repository root as the working directory
and `serve 8086 attendance-service/data/schedules.sqlite` as the program arguments.
The API binds to `127.0.0.1` and accepts the token in
`Authorization: Bearer <token>`. The service initializes its schema on first
startup and reloads the same database after a restart. The default data
directory is excluded from Git.

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/schedules` | Schedule definition | `201` with version 1 and a `Location` header |
| `POST /api/schedules/{id}/versions` | Full schedule definition and integer `previousVersion` | `201` with the next version and a `Location` header |
| `GET /api/schedules` | Optional `id` query parameter | `200` with all matching versions ordered by ID and version |
| `GET /api/schedules/{id}/versions/{version}` | Schedule ID and version in the path | `200` with that exact version |

Example definition for reception

```json
{
  "name": "Reception",
  "zone": "Atlantic/Canary",
  "workingDays": ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"],
  "periods": [{"start": "22:00", "end": "06:00", "endDayOffset": 1}]
}
```

Responses include the definition, `id`, `version`, `createdAt` in UTC and the
derived `kind`. Editing keeps the same ID and appends a version. SQLite stores
the version and all its periods in one transaction. If a revision was based
on an older version, the API returns `409 schedule_version_conflict`.
Invalid inputs, unauthorized requests, unknown schedules or versions and
storage failures return an error object with `code` and `message`.

### Assign a schedule to an employee

Start the employee and building services, then set
`ATTENDANCE_EMPLOYEE_API_TOKEN` and `ATTENDANCE_BUILDING_API_TOKEN` in the
attendance service environment to match their respective API tokens.
The default directory addresses are `http://127.0.0.1:8081` and
`http://127.0.0.1:8083`. Set `ATTENDANCE_EMPLOYEE_SERVICE_URL` and
`ATTENDANCE_BUILDING_SERVICE_URL` if the directories run elsewhere.

Use the attendance service bearer token for these requests.

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/assignments` | Employee ID, building ID, schedule ID, version and inclusive date bounds | `201` with the assignment and a `Location` header |
| `GET /api/assignments` | Query parameters `employee`, `from` and `to` | `200` with assignments whose date ranges intersect the query |
| `GET /api/assignments/{id}` | Assignment ID | `200` with the saved assignment |

Use a registered active employee and building and a version returned by the
schedule API. This example assigns version 1 for two work dates.

```json
{
  "employee": "employee-001",
  "building": "hotel-001",
  "scheduleId": "c1bce99c-1ab3-4f4d-8fdc-5ffe585302e1",
  "scheduleVersion": 1,
  "from": "2026-12-14",
  "to": "2026-12-15"
}
```

Editing a schedule preserves the version used by existing assignments. An
employee can have one assignment per local work date across buildings. A
shift starting on the final assigned date may finish the following day. If
it overlaps another assigned shift, the API returns `409 assignment_conflict`.
Inactive registrations also return `409`, unknown registrations return
`404` and an unavailable directory returns `503`. Existing SQLite databases
are migrated on startup.

### Apply a schedule exception to an assigned date

Use the attendance API bearer token and the ID returned when creating the
assignment. The date must be inside the assignment's inclusive date range.

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/assignments/{id}/exceptions` | `date`, `kind` and replacement `periods` when applicable | `201` with the recorded exception |
| `GET /api/assignments/{id}/exceptions` | Assignment ID | `200` with its exception history ordered by date and revision |
| `GET /api/assignments/{id}/workday?date=2026-12-15` | Assignment ID and date | `200` with UTC periods, expected minutes and the applied exception ID when present |

A day off has zero expected minutes.

```json
{"date":"2026-12-15","kind":"DAY_OFF"}
```

A replacement sets the periods for that date. Times use the zone of the
assigned schedule version.

```json
{
  "date": "2026-12-15",
  "kind": "REPLACEMENT",
  "periods": [{"start": "22:00", "end": "04:00", "endDayOffset": 1}]
}
```

Each change appends a revision with its recording time and authenticated
actor. The shared attendance token identifies the `attendance-admin`
principal. The API applies the latest revision for that date and retains
both the earlier revisions and the original schedule version.

The API rejects past or already-started workdays with
`409 workday_already_started`. It returns `409 assignment_conflict` if
the replacement overlaps another effective shift, including one that
crosses midnight. A rejected request leaves the previous revision intact.

### Evaluate a punch

`EvaluatePunch` takes the captured event, the employee's assignment calendars
and their latest accepted punch, when present. It applies the effective
periods, including dated exceptions, and returns a decision.

- Entries are allowed from the scheduled start up to the scheduled end,
  exclusive, at the assigned building. An entry after the start is late.
- An exit must follow the matching entry and use the same building. The exit
  window runs through one hour after the scheduled end and closes when the
  next scheduled period starts. An exit before the scheduled end is early.
- Duplicate entries, orphan exits and timestamps at or before the latest
  accepted punch have explicit rejection reasons. If a valid entry starts a
  new period after an unmatched entry, the decision carries the missing
  exit's entry ID.
- A period that crosses midnight keeps the work date on which it began.
  Accepted decisions carry the assignment, schedule version and exception ID
  when applicable.

Maven tests cover entry, exit, calendar changes, split gaps and overnight
boundaries.

### Import archived punches

Configure employee assignments before importing punches. From the repository
root, run one scan of the data lake with this command.

```text
java -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar import attendance-service/data/schedules.sqlite datalake
```

For regular imports while the schedule API is running, append the data lake
path to the existing server arguments.

```text
java -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar serve 8086 attendance-service/data/schedules.sqlite datalake
```

The importer reads complete JSONL records in storage sequence order. A gap
pauses the import at the last consecutive record until the missing event
appears. SQLite keeps each event ID, relative file path, line number and
decision, including its reason or assigned period. When the importer restarts,
it checks the saved checkpoint and resumes after it. Use the same append-only
data lake with that database.

### Read a daily attendance summary

After importing punches, query a local work date using the same database.

```text
java -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar summary attendance-service/data/schedules.sqlite 2026-12-14
```

The command calculates the summary on demand from a read-only SQLite snapshot.
It lists every employee assigned on that date, including days off and employees
who never punched. Expected time comes from the effective schedule, including
dated exceptions. Worked time adds the elapsed time between each accepted
entry and its matched exit. Split gaps contribute zero time. An overnight
shift belongs to the local work date on which the period started.

The signed deviation is worked time minus expected time. The calculation
keeps full time precision until it displays whole minutes. For example, an
08:15 entry and 16:00 exit on an 08:00–16:00 schedule produce 480 expected
minutes, 465 worked minutes and a deviation of −15 minutes.

Each period shows its status and flags late arrivals and early departures.
After a period ends without an entry, the report marks it absent. An
unmatched entry stays pending through the exit window and becomes a missing
exit once the window closes. Open or missing shifts contribute zero worked
time and make the day's totals provisional.

### Query attendance history

The attendance API accepts the same administrator bearer token as the schedule
routes. Use `GET /api/attendance?from=2026-12-14&to=2026-12-15` for an inclusive
range of local work dates. Add `employee=employee-001` to select one employee
and `incidentsOnly=true` to select days with at least one incidence.

The response is a JSON array ordered by work date and employee. Each record
contains the assignment and schedule version, daily minute totals, a
provisional flag and scheduled periods with their accepted punch IDs and
incidences. A successful search with no matching workdays returns `[]`.
Invalid query parameters return `400`. Unavailable attendance data returns
`503 attendance_unavailable`.

### Read a punch result and current presence

These endpoints also use the attendance administrator bearer token.

| Route | Successful response |
| --- | --- |
| `GET /api/punches/{eventId}` | `200` with `accepted` or `rejected`, the decision time and any rejection reason. An accepted exit includes the matching entry ID. |
| `GET /api/presence/{employee}` | `200` with a state, calculation time, and the work date and building when an assignment or shift applies. |

A valid event ID returns `404 punch_not_found` until a decision is stored.
Presence considers accepted punches through the calculation time. Its states
are `AWAITING_ENTRY` during a scheduled period before entry, `PRESENT` during
an open shift, `PENDING_EXIT` through the permitted exit window, and
`OFF_DUTY` after a shift ends or when no period applies. A pending overnight
exit retains the shift's starting work date. Completed periods and expired
exit windows remain visible in history.

For employees with no local assignments, presence uses the employee directory
configuration to distinguish `OFF_DUTY` from `404 employee_not_found`.
Unavailable SQLite or employee directory reads return `503 attendance_unavailable`.

## Schedule definition page

Start `attendance-service` on port 8086, then start `attendance-web` from the
repository root. Give the web process the same `ATTENDANCE_ADMIN_TOKEN` as
the API and set `ATTENDANCE_ADMIN_WEB_PASSWORD` for the browser sign-in.

```powershell
mvn -pl attendance-web package
java -jar attendance-web/target/attendance-web-1.0-SNAPSHOT.jar http://127.0.0.1:8086 8087
```

In IntelliJ, use `software.ulpgc.attendance.web.infrastructure.Main` with
module `attendance-web`, the repository root as the working directory and
`http://127.0.0.1:8086 8087` as program arguments. Open
[the schedules page](http://127.0.0.1:8087/schedules) and sign in as `admin`
with the web password.

Select **New schedule** to enter a name, time zone, working days and periods.
Use **Add period** for a split shift and **Next day** for a period ending after
midnight. In `Atlantic/Canary`, the hotel examples use 08:00–16:00 for
Administration on weekdays, 10:00–14:00 and 18:00–22:00 for Restaurant on
every day, and 22:00–06:00 with **Next day** for Reception on every day.

The weekly grid displays the latest definition of each schedule and its
recurring working days. The arrows change the calendar dates. The Java web
server keeps the API token server-side and forwards schedule requests to
`attendance-service`, which validates and stores the definitions in SQLite.

### Assign a schedule and apply a workday exception

Start the employee and building directories and register at least one active
employee and hotel. Set `ATTENDANCE_EMPLOYEE_API_TOKEN` and
`ATTENDANCE_BUILDING_API_TOKEN` in both `attendance-service` and
`attendance-web`. Each must match its directory's token. Both applications
also read the optional `ATTENDANCE_EMPLOYEE_SERVICE_URL` and
`ATTENDANCE_BUILDING_SERVICE_URL` settings. They default to ports 8081 and 8083.

Open **Assignments** on the schedule page. Choose **Assign schedule** and
select the active employee, hotel, schedule version and inclusive date range.
To reopen an assignment later, search by employee ID and dates. Use **View
calendar** and choose a work date to see its periods and expected minutes.

Select **Add exception** after loading a workday. Choose **Day off** to clear
its expected time or **Replacement periods** to define a different shift.
The page reloads the effective workday after saving. Java reports invalid
periods, conflicting assignments and changes to workdays that already started.
The form preserves the entered values so they can be corrected.

### Clock in and out from the browser

Start the directories, ActiveMQ, the storer, `attendance-service` with its Data
Lake path, and the HTTP mode of `tracking-service` on port 8085. Use the same
Data Lake path for the storer and attendance importer. In `attendance-web`
set `ATTENDANCE_EMPLOYEE_API_TOKEN` and the same `TRACKING_SUBMISSION_TOKEN`
used by tracking. Set `ATTENDANCE_TRACKING_SERVICE_URL` if tracking listens
somewhere other than `http://127.0.0.1:8085`.

Open [Clock In/Out](http://127.0.0.1:8087/clock), select an active employee
and submit a punch at the hotel shown on the page. A queued submission is
checked for an attendance decision for up to ten seconds. **Refresh result**
checks the same ID after that window. **Retry delivery** uses the original
ID if the delivery could not be confirmed. The current attempt stays in the
same browser tab on reload.

An accepted decision updates the presence lookup and the page's recent
punches. A rejected decision shows its reason. The service tokens remain in
Java, and the tracking device supplies the building and captured timestamp.

### View attendance history

Open [History](http://127.0.0.1:8087/history) and choose an inclusive date range.
Enter an employee ID to restrict the search or select **Incidents only** to keep
days with a finding. Daily results include expected, worked and signed deviation
minutes. Each period shows its status and accepted punches in UTC. An incomplete
day is marked provisional.

Select an incidence label to view its previous justifications and enter a
reason. Saved reasons appear with their actor and recording time in the same
dialog. Expected, worked and deviation minutes remain visible in the history.

The history API also returns a stable `incidenceRefs[].id` for each finding.
The protected `GET /api/incidences/{id}/justifications` lists its recorded
reasons. Posting to that route with a UUID `requestId` and a nonblank `reason`
adds a record with the authenticated actor and UTC time. Retrying the same
request returns the original record. The original finding and minute totals
remain in attendance history.

## Planned system architecture

```text
tracking-service -> ActiveMQ -> storer -> datalake
datalake -> attendance-service -> SQLite
employee-admin -> employee-service API
building-admin -> building-service API
attendance-web -> attendance-service API
attendance-web -> tracking-service HTTP API
```

Service URLs, broker credentials, building identity and runtime storage settings
will be loaded from external JSON/YAML configuration. Real credentials and runtime
datalake files must not be committed. ActiveMQ runs independently through Docker
Compose. Tracking publishes validated punches to the queue and the storer
archives them. The attendance service stores schedule versions and decisions
and serves the history and presence queries. Nginx routes the local web
hostnames through Consul when the discovery overlay is enabled.

## Run the application stack in Docker Compose

Fill in the token and password placeholders from `.env.example` in your
local `.env`. Package the Java modules, build the shared runtime image and
start the Compose applications.

```powershell
mvn -B package
docker compose -f compose.yaml -f compose.apps.yaml build employee-service
docker compose -f compose.yaml -f compose.apps.yaml up -d --no-build
```

Open [attendance](http://127.0.0.1:8087/schedules),
[employee administration](http://127.0.0.1:8082/) or
[building administration](http://127.0.0.1:8084/) and sign in as `admin`
using `ATTENDANCE_ADMIN_WEB_PASSWORD`. Service-to-service calls use Compose
names. The tracking configuration uses `hotel-001`. Register it and a
fictional employee before creating an assignment or submitting a punch.

Named volumes keep directory records, tracking submissions, the attendance
database and the archive across container recreation. The storer can write
to the archive. The attendance importer mounts it read-only. Stop the
stack with `docker compose -f compose.yaml -f compose.apps.yaml down`.
[Docker Compose startup and dependency conditions](https://docs.docker.com/compose/how-tos/startup-order)

Include `-f compose.discovery.yaml` after the two Compose files to start the
local Consul agent and Nginx. Use the same three files for `up` and `down`.
Consul checks TCP reachability for the three web applications and advertises
passing services inside the Compose network. [Consul service discovery on Docker](https://developer.hashicorp.com/consul/docs/discover/docker)

```powershell
docker compose -f compose.yaml -f compose.apps.yaml -f compose.discovery.yaml up -d --no-build
```

Open [attendance](http://attendance.localhost:8080/schedules),
[employee administration](http://employees.localhost:8080/) or
[building administration](http://buildings.localhost:8080/). Nginx resolves
the upstream addresses through Consul DNS and refreshes the answers as
the services change. [Nginx dynamic DNS resolution](https://nginx.org/en/docs/http/ngx_http_upstream_module.html)

## Create fictional hotel data

From the repository root, package the modules and run the fixture generator
with JDK 27. The commands below use the Windows classpath separator. Use
`:` in place of `;` on Linux or macOS.

```powershell
mvn -B package
$demoClasspath = 'attendance-service/target/attendance-service-1.0-SNAPSHOT.jar;employee-service/target/employee-service-1.0-SNAPSHOT-app.jar;building-service/target/building-service-1.0-SNAPSHOT-app.jar'
java --enable-native-access=ALL-UNNAMED -cp $demoClasspath scripts/AttendanceDemo.java historical target/demo-history
java --enable-native-access=ALL-UNNAMED -cp $demoClasspath scripts/AttendanceDemo.java live target/demo-live
```

Each run requires a new output directory. Both modes create three fictional
employees, Hotel Mar del Sol (`hotel-001`), and the corresponding schedule
versions and assignments. Files created under `target/` are ignored by Git
and removed by `mvn clean`.

### Replay 14 December 2026

Import the eight archived punches and print the workday summary.

```powershell
java --enable-native-access=ALL-UNNAMED -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar import target/demo-history/schedules.sqlite target/demo-history/datalake
java --enable-native-access=ALL-UNNAMED -jar attendance-service/target/attendance-service-1.0-SNAPSHOT.jar summary target/demo-history/schedules.sqlite 2026-12-14
```

| Employee | Schedule | Expected | Worked | Deviation |
| --- | --- | ---: | ---: | ---: |
| `employee-001` | Administration, 08:00–16:00 | 480 min | 465 min | −15 min |
| `employee-002` | Restaurant, 10:00–14:00 and 18:00–22:00 | 480 min | 465 min | −15 min |
| `employee-003` | Reception, 22:00–06:00 next day | 480 min | 480 min | 0 min |

Administration shows a late arrival. Restaurant shows an early departure.
Reception's exit on 15 December counts toward the shift on 14 December.
To view the same results in the browser, start `attendance-service` with
`serve 8086 target/demo-history/schedules.sqlite target/demo-history/datalake`.
Start [attendance-web](#schedule-definition-page) and filter
[History](http://127.0.0.1:8087/history) to 14 December 2026.

### Clock in and out today

The live dataset covers yesterday through seven days from today in
`Atlantic/Canary`. It starts with an empty archive and uses a dedicated
ActiveMQ queue. Start the broker with `docker compose up -d --wait broker`.
Use the [local service credentials](#send-a-punch-to-activemq) and the
[web credentials](#clock-in-and-out-from-the-browser). In separate terminals
or IntelliJ run configurations, start the services on the default ports with
these arguments and the repository root as the working directory.

| Module | Program arguments |
| --- | --- |
| `employee-service` | `8081 target/demo-live/employees.json` |
| `building-service` | `8083 target/demo-live/buildings.json` |
| `storer` | `target/demo-live/storer.json` |
| `tracking-service` | `serve 8085 target/demo-live/tracking.json target/demo-live/submissions.sqlite` |
| `attendance-service` | `serve 8086 target/demo-live/schedules.sqlite target/demo-live/datalake` |
| `attendance-web` | `http://127.0.0.1:8086 8087` |

Open [Clock In/Out](http://127.0.0.1:8087/clock) and use the employee whose
shift is active. Administration works weekdays. Restaurant and Reception
work daily. The normal attendance rules and capture times apply to these
punches.

## Remaining delivery requirements

The final application must include web pages for attendance, history and
incidence queries, and schedule definition alongside employee and building
administration. The schedule, assignment, exception, clock-in and history
workflows are available.

The final README will add actual startup commands/configuration, HTTP and message
contracts, implemented architecture, all three required
screenshots, the chosen personal contribution and verified limitations.
