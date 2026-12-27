<h1 align="center">Hotel Staff · Attendance Control</h1>

<p align="center">
  <strong>Manage hotel shifts and record attendance in the browser</strong><br>
  Assign a schedule, clock in and out, and review the minutes worked across split and overnight shifts.
</p>

<p align="center">
  <img alt="Java 27" src="https://img.shields.io/badge/Java-27-F89820.svg?style=flat-square">
  <img alt="Maven 3.9.16" src="https://img.shields.io/badge/Maven-3.9.16-C71A36.svg?style=flat-square">
  <img alt="Javalin 7.2.4" src="https://img.shields.io/badge/Javalin-7.2.4-1769AA?style=flat-square">
  <img alt="Consul 1.22.7" src="https://img.shields.io/badge/Consul-1.22.7-6942A8.svg?style=flat-square">
  <img alt="Docker Compose 5.6.0" src="https://img.shields.io/badge/Docker_Compose-5.6.0-176CB3.svg?style=flat-square">
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#record-a-shift">Clock in/out</a> ·
  <a href="#hotel-demo">Demo</a> ·
  <a href="#system-architecture">Architecture</a> ·
  <a href="#from-a-click-to-a-workday">Punch flow</a> ·
  <a href="#verification">Tests</a>
</p>

## Table of contents

| # | Section | # | Section |
| :---: | --- | :---: | --- |
| 1 | [Quick start](#quick-start) | 6 | [HTTP contract](#http-contract) |
| 2 | [Manage attendance](#manage-attendance) | 7 | [Data model and persistence](#data-model-and-persistence) |
| 3 | [Build and configuration](#build-and-configuration) | 8 | [Design contribution](#design-contribution) |
| 4 | [System architecture](#system-architecture) | 9 | [Hotel demo](#hotel-demo) |
| 5 | [Hexagonal architecture](#hexagonal-architecture) | 10 | [Verification](#verification) |

## Quick start

This individual Software Engineering II project tracks hotel attendance in the Canary Islands.
A workday can contain one continuous shift, two separate periods or a night shift.
The hotel compares each accepted pair of punches with the employee's assigned hours.

| Goal | Start here |
| --- | --- |
| Register staff and try a real-time punch | [Start the full stack](#start-the-full-stack) and [set up the hotel](#set-up-the-hotel) |
| Check a late arrival and an overnight shift at any time | [Replay the historical demo](#replay-14-december-2026) with Java and Maven |
| Use three preassigned employees with the current clock | [Run the live demo](#clock-in-and-out-today) with local Java services and a Docker broker |

### Start the full stack

Start Docker with Linux containers and open PowerShell. The examples below use
JDK 27, Maven 3.9.16 and Docker Compose 5.6.0. [Check the local tool versions](#build-and-configuration).
Run from the repository root. The default host ports are `8080`, `8082`, `8084`, `8087` and `61616`.
Maven packages the Java modules. Docker uses the resulting JARs to build
one runtime image for all eight applications.

On a fresh checkout, generate separate local passwords and tokens for the blank
settings in [.env.example](.env.example). If you already have a configured `.env`,
keep it and skip this block.

```powershell
if (!(Test-Path .env)) {
    Get-Content .env.example | ForEach-Object {
        if ($_ -match '^[A-Z_]+=$') { $_ + [guid]::NewGuid().ToString('N') } else { $_ }
    } | Set-Content -Encoding ascii .env
}
```

Open `.env` locally and find `ATTENDANCE_ADMIN_WEB_PASSWORD`. Sign in as
`admin` with that value on all three pages. Keep `.env` private.

```powershell
mvn -B package
$stack = @('-f', 'compose.yaml', '-f', 'compose.apps.yaml', '-f', 'compose.discovery.yaml')
docker compose @stack config --quiet
docker compose @stack build employee-service
docker compose @stack up -d --no-build --wait
docker compose @stack ps
```

| Application | Through Nginx | Direct web port |
| --- | --- | --- |
| Employees | [Register staff](http://employees.localhost:8080/) | [8082](http://127.0.0.1:8082/) |
| Buildings | [Register the hotel](http://buildings.localhost:8080/) | [8084](http://127.0.0.1:8084/) |
| Attendance | [Schedules](http://attendance.localhost:8080/schedules) · [Clock In/Out](http://attendance.localhost:8080/clock) · [History](http://attendance.localhost:8080/history) | [8087](http://127.0.0.1:8087/schedules) |

A fresh stack has no employees or buildings. [Create the hotel and assign a shift](#set-up-the-hotel)
before clocking in. If Nginx returns `502` during startup, wait for the Consul
checks to pass and retry. Use the same PowerShell window for these commands.

| Task | Command |
| --- | --- |
| Follow a punch through the services | `docker compose @stack logs -f tracking-service storer attendance-service` |
| Stop and keep the named volumes | `docker compose @stack down` |
| Start again with saved records | `docker compose @stack up -d --no-build --wait` |
| Run without Nginx and Consul | Omit `'-f', 'compose.discovery.yaml'` from `$stack` before building and use the direct links |

## Manage attendance

### Set up the hotel

1. Open **Buildings** on port `8084`. Register `hotel-001` as `Hotel Mar del Sol`.
   The [Compose tracking configuration](ops/compose/tracking.json) uses this exact building ID.
2. Open **Employees** on port `8082`. Register `employee-001` as `Avery Hall`.
3. Open **Schedules** on port `8087`. Select **New schedule** and use
   `Atlantic/Canary`. For an immediate test, include today and choose a period
   that covers the current local time. For example, at 10:30 use 10:00–12:00.
4. Choose **Assignments** → **Assign schedule**. Select Avery, the hotel and the saved
   schedule version. Include today in the date range. Check **View calendar**
   for the effective periods before [clocking in](#record-a-shift).

Both directories keep deactivated records available for history. If the ID
already exists, look it up before trying to register it again.

### Record a shift

**Shared access.** Everyone signs in with the same `admin` account. The selected
employee ID determines whose attendance is recorded. Anyone with the shared
password can submit a punch for another employee.

1. Open [Clock In/Out](http://127.0.0.1:8087/clock) or use
   [Clock In/Out through Nginx](http://attendance.localhost:8080/clock)
   with the discovery stack. Sign in as `admin` with `ATTENDANCE_ADMIN_WEB_PASSWORD`.
2. Check the hotel and select your name and ID under **Employee**. Check
   **Current presence**. **Awaiting entry** means your scheduled period is
   open and you can clock in. Tracking supplies the hotel and timestamp.
3. Select **Clock in** once. Wait for **Punch accepted** under **Punch result**
   and check that **Current presence** changes to **Present**.
4. At the end of the period, select the same employee and choose **Clock out**.
   Wait for **Punch accepted** again. For a split shift, clock out before
   the break and clock in again when the second period starts.
5. Open [History](#view-attendance-history) and filter by employee ID and
   shift start date. For a shift that crosses midnight, use the date of entry.

| Punch result | What to do |
| --- | --- |
| **Confirmation pending** | After ten seconds, choose **Refresh result** in the same tab to check the original ID. |
| **Delivery unconfirmed** | Select **Retry delivery** to reuse the original punch ID and timestamp. |
| **Punch rejected** | Read the reason and check the hotel, assigned period and previous entry. |

### Troubleshooting the first shift

| Symptom | Check |
| --- | --- |
| The employee list is empty | Register an active employee on port `8082`, then reload **Clock In/Out**. |
| The hotel is unavailable | Check that tracking is running and that the web and tracking submission tokens match. |
| **Off duty** | Open **View calendar** for the employee. Check the date, local time, working day and any exception. |
| A browser shows `401` on port `8081` | Open [Employee administration](http://127.0.0.1:8082/) instead. Port `8081` expects the employee API bearer token. |

### View attendance history

Open [History](http://127.0.0.1:8087/history) and choose an inclusive date range.
Enter an employee ID to restrict the search or select **Incidents only** to keep
days with a finding. Daily results include expected, worked and signed deviation
minutes. Each period shows its status and accepted punches in UTC. An incomplete
day is marked provisional.

Select an incidence label to view its previous justifications and enter a
reason. Saved reasons appear with their actor and recording time in the same
dialog. Expected, worked and deviation minutes remain visible in the history.

**Example.** Jamie works 10:00–14:00 and 18:00–22:00. Clock in at 10:00,
clock out at 14:00, clock in again at 18:00 and clock out at 21:45.
History shows 465 worked minutes and a 15-minute early departure.
The four-hour break adds zero minutes.

### Manage schedules and exceptions

Select **New schedule** to enter a name, time zone, working days and periods.
Use **Add period** for a split shift and **Next day** for a period ending after
midnight. In `Atlantic/Canary`, the hotel examples use 08:00–16:00 for
Administration on weekdays, 10:00–14:00 and 18:00–22:00 for Restaurant on
every day, and 22:00–06:00 with **Next day** for Reception on every day.

The weekly grid displays the latest definition of each schedule and its
recurring working days. The arrows change the calendar dates. The Java web
server keeps the API token server-side and forwards schedule requests to
`attendance-service`, which validates and stores the definitions in SQLite.

Open **Assignments** on the schedule page. Choose **Assign schedule** and
select the active employee, hotel, schedule version and inclusive date range.
To reopen an assignment later, search by employee ID and dates. Use **View
calendar** and choose a work date to see its periods and expected minutes.

Select **Add exception** after loading a workday. Choose **Day off** to clear
its expected time or **Replacement periods** to define a different shift.
The page reloads the effective workday after saving. Java reports invalid
periods, conflicting assignments and changes to workdays that already started.
The form preserves the entered values so they can be corrected.

## Build and configuration

The [root Maven project](pom.xml) builds all twelve modules together. Run
commands from the repository root. Module paths include the group directory,
while Java package names and Maven artifact IDs stay the same.

| Directory | Contents |
| --- | --- |
| [apps](apps/) | Three browser applications for employees, buildings and attendance |
| [services](services/) | Four HTTP services and the ActiveMQ consumer `storer` |
| [libraries](libraries/) | Shared domain types, directory client, punch archive and administration UI |
| [ops/compose](ops/compose/) | Docker image, tracking and storage settings, Consul and Nginx |
| [scripts](scripts/) | Demo data and end-to-end checks |

All twelve modules inherit Java 27 and project version `1.0-SNAPSHOT` from the
[root POM](pom.xml). Set `JAVA_HOME` to JDK 27 and put Maven on `PATH`.
In IntelliJ IDEA, select the same JDK for the Maven runner.

| Local tool | Version used on Windows | Check |
| --- | --- | --- |
| OpenJDK | `27+35-2325` | `java -version` |
| Apache Maven | `3.9.16` | `mvn -version` |
| PowerShell | `7.7.0` | `$PSVersionTable.PSVersion` |
| Docker CLI | `29.8.2` | `docker --version` |
| Docker Compose | `5.6.0` | `docker compose version` |

Maven resolves Javalin `7.2.4`, Gson `2.15.0`, SQLite JDBC `3.54.1.0`,
the ActiveMQ client `6.4.0`, SLF4J Simple `2.0.20` and JUnit Jupiter `5.11.4`.
The [Java image](ops/compose/Dockerfile) uses `eclipse-temurin:27-jre`.
[Compose](compose.yaml) runs `apache/activemq:6.4.0`. The [discovery overlay](compose.discovery.yaml)
adds `hashicorp/consul:1.22.7` and `nginx:1.28-alpine`. The Nginx tag tracks
the 1.28 series. Run `docker compose @stack exec nginx nginx -v` to check
the patch version in a running stack.

### Build commands

| Task | Command from the repository root |
| --- | --- |
| Build all modules and run the tests | `mvn clean verify` |
| Package executable JARs | `mvn package` |
| Test tracking with its dependencies | `mvn -pl services/tracking-service -am test` |

### Ports and credentials

The web apps use HTTP Basic authentication. Java sends bearer tokens to the
APIs. A browser visiting a protected API directly may receive `401`. Use the
web ports for interactive work. Compose keeps the Java APIs internal.

| Process | Port | Local configuration |
| --- | ---: | --- |
| `employee-service` | 8081 | `ATTENDANCE_ADMIN_TOKEN` set to the employee API token |
| `employee-admin` | 8082 | Same token as the employee service and the web password |
| `building-service` | 8083 | `ATTENDANCE_ADMIN_TOKEN` set to the building API token |
| `building-admin` | 8084 | Same token as the building service and the web password |
| `tracking-service` | 8085 | `TRACKING_EMPLOYEE_API_TOKEN`, `TRACKING_BUILDING_API_TOKEN`, `TRACKING_SUBMISSION_TOKEN` and broker credentials |
| `attendance-service` | 8086 | `ATTENDANCE_ADMIN_TOKEN`, `ATTENDANCE_EMPLOYEE_API_TOKEN` and `ATTENDANCE_BUILDING_API_TOKEN` |
| `attendance-web` | 8087 | Same three attendance values, `TRACKING_SUBMISSION_TOKEN` and `ATTENDANCE_ADMIN_WEB_PASSWORD` |
| `storer` | — | Same broker credentials and queue as tracking |
| ActiveMQ Classic | 61616 | `ACTIVEMQ_CONNECTION_USER` and `ACTIVEMQ_CONNECTION_PASSWORD` for Java clients |
| Nginx | 8080 | Routes by hostname using Consul DNS on internal port `8600` |

Compose reads the root `.env` and maps each token to its callers in
[compose.apps.yaml](compose.apps.yaml). Local Java processes read their own
environment. In IntelliJ, choose the module's `Main`, set the repository root
as the working directory and put the values in **Environment variables**.

Match the directory tokens in tracking, attendance and the web process to
the corresponding employee and building tokens. For local directory addresses
outside the default ports, set `ATTENDANCE_EMPLOYEE_SERVICE_URL` and
`ATTENDANCE_BUILDING_SERVICE_URL` in attendance and the web process. Tracking
reads both addresses from its JSON configuration.

Point the storer and attendance importer at the same archive. In `attendance-web`,
set `ATTENDANCE_TRACKING_SERVICE_URL` if tracking listens somewhere other than
`http://127.0.0.1:8085`.

<details>
<summary>Run directory APIs and administration pages separately</summary>

#### Run the employee service

Build from the repository root. In PowerShell, set a local development token and
start the executable JAR:

```powershell
mvn -pl services/employee-service -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Local employee API token'
java -jar services/employee-service/target/employee-service-1.0-SNAPSHOT-app.jar 8081 services/employee-service/data/employees.json
```

The arguments select the port and data file. The service binds to
`127.0.0.1`. All employee requests require
`Authorization: Bearer <token>` with the value configured at startup. Keep the
token out of source control and use fictional employee data. Stop the service
with Ctrl+C.

#### Run employee administration

Start the employee service first. Then open a second PowerShell window in the
repository root and run:

```powershell
mvn -pl apps/employee-admin -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same token used by employee-service'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Password for the web user admin'
java -jar apps/employee-admin/target/employee-admin-1.0-SNAPSHOT-app.jar http://127.0.0.1:8081 8082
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

#### Run the building service

Build from the repository root with `mvn -pl services/building-service -am package`.
In PowerShell, set the local administration token and start the executable JAR:

```powershell
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Local building API token'
java -jar services/building-service/target/building-service-1.0-SNAPSHOT-app.jar 8083 services/building-service/data/buildings.json
```

In IntelliJ IDEA, run `software.ulpgc.attendance.building.infrastructure.Main`
in `building-service`. Set the working directory to the repository root, pass
`8083 services/building-service/data/buildings.json` as the program arguments and set
`ATTENDANCE_ADMIN_TOKEN` in the environment variables.

The service listens on `127.0.0.1` and requires
`Authorization: Bearer <token>` on every request.

#### Run building administration

Start `building-service` first. Then open a second PowerShell window in
the repository root:

```powershell
mvn -pl apps/building-admin -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same token used by building-service'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Password for the web user admin'
java -jar apps/building-admin/target/building-admin-1.0-SNAPSHOT-app.jar http://127.0.0.1:8083 8084
```

In IntelliJ IDEA, run
`software.ulpgc.attendance.buildingadmin.infrastructure.Main` in
`building-admin`. Set `http://127.0.0.1:8083 8084` as **Program arguments**
and set both variables in **Environment variables**.

Open `http://127.0.0.1:8084/` and sign in as `admin` with the configured web
password. Register a physical property with its building ID and name. The
directory shows active and inactive buildings and supports filtering by name
or ID. Deactivating a building keeps its record in the directory.

</details>

<details>
<summary>Start ActiveMQ, simulate a punch or run the tracking API</summary>

#### Broker only

After preparing `.env` in [Quick start](#start-the-full-stack), run the broker independently.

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

#### Run a simulated punch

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
services/tracking-service/configuration.example.json employee-001;in
```

Use `employee-001;out` to simulate a departure. To run from PowerShell, build
from the repository root and use the executable JAR.

```powershell
mvn -pl services/tracking-service -am package
$env:TRACKING_EMPLOYEE_API_TOKEN = Read-Host -MaskInput 'Token configured in employee-service'
$env:TRACKING_BUILDING_API_TOKEN = Read-Host -MaskInput 'Token configured in building-service'
java -jar services/tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar services/tracking-service/configuration.example.json 'employee-001;in'
```

The example JSON defines `building`, `source`, `employeeServiceUrl` and
`buildingServiceUrl`. Copy it to `services/tracking-service/configuration.local.json`
to use a different building, device or service address, then pass the new path.
Use the building and employee IDs shown in the administration panels. For an
existing configuration, add a nonblank `source` such as `lobby-01`.

The output for a valid punch is one JSON line with the current timestamp.
Unknown or inactive records, invalid input and API failures produce a message
on standard error and exit with status 1 without emitting a punch.

#### Send a punch to ActiveMQ

Copy `services/tracking-service/configuration.example.json` to
`services/tracking-service/configuration.local.json` and add a `broker` object.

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
java -jar services/tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar services/tracking-service/configuration.local.json 'employee-001;in'
```

Tracking prints `Queued punch <eventId>` after ActiveMQ confirms the persistent
send. The queue retains the event until a consumer handles it. If the broker
cannot confirm the send, tracking reports the error and exits with status 1.
Running the command again creates a new punch, so it may duplicate a send
whose confirmation was lost.
#### Tracking HTTP server

Start the employee and building APIs and the ActiveMQ broker. Use the same
tracking configuration with its `broker` section and the same directory and
broker environment variables as the CLI. Set a separate `TRACKING_SUBMISSION_TOKEN`
for the caller of this endpoint.

```powershell
$env:TRACKING_SUBMISSION_TOKEN = Read-Host -MaskInput 'Tracking submission token'
java -jar services/tracking-service/target/tracking-service-1.0-SNAPSHOT-app.jar serve 8085 services/tracking-service/configuration.local.json
```

In IntelliJ, use `software.ulpgc.attendance.tracking.infrastructure.Main` with
the `tracking-service` module, repository root as the working directory and
`serve 8085 services/tracking-service/configuration.local.json` as program arguments.
The service listens on loopback. The optional fourth argument changes the
local database from `services/tracking-service/data/submissions.sqlite`. Keep that
database across restarts so the service can recognize retried events.

</details>

<details>
<summary>Run the archive writer, attendance API and web server separately</summary>

#### Run the storer

Start the local broker and set `ACTIVEMQ_CONNECTION_USER` and
`ACTIVEMQ_CONNECTION_PASSWORD` in the Java run environment to the connection
values from `.env`. From the repository root, build and start the consumer.

```powershell
mvn -pl services/storer -am package
java -jar services/storer/target/storer-1.0-SNAPSHOT-app.jar services/storer/configuration.example.json
```

In IntelliJ, run `software.ulpgc.attendance.storer.infrastructure.Main` with
the `storer` module, the repository root as the working directory and
`services/storer/configuration.example.json` as the program argument. Use Ctrl+C to stop.

Copy the example to `services/storer/configuration.local.json` to change `brokerUrl`,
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

#### Run the schedule API

Build the attendance service, set `ATTENDANCE_ADMIN_TOKEN` to a local
development token and start the service from the repository root.

```powershell
mvn -pl services/attendance-service -am package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Local attendance API token'
java -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar serve 8086 services/attendance-service/data/schedules.sqlite
```

In IntelliJ, run `software.ulpgc.attendance.schedule.infrastructure.Main` with
the `attendance-service` module, the repository root as the working directory
and `serve 8086 services/attendance-service/data/schedules.sqlite` as the program arguments.
The API binds to `127.0.0.1` and accepts the token in
`Authorization: Bearer <token>`. The service initializes its schema on first
startup and reloads the same database after a restart. The default data
directory is excluded from Git.

#### Attendance web

Start `attendance-service` on port 8086, then start `attendance-web` from the
repository root. Give the web process the same `ATTENDANCE_ADMIN_TOKEN` as
the API and set `ATTENDANCE_ADMIN_WEB_PASSWORD` for the browser sign-in.

```powershell
mvn -pl apps/attendance-web package
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same attendance API token'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Web password for admin'
java -jar apps/attendance-web/target/attendance-web-1.0-SNAPSHOT.jar http://127.0.0.1:8086 8087
```

In IntelliJ, use `software.ulpgc.attendance.web.infrastructure.Main` with
module `attendance-web`, the repository root as the working directory and
`http://127.0.0.1:8086 8087` as program arguments. Open
[the schedules page](http://127.0.0.1:8087/schedules) and sign in as `admin`
with the web password.

</details>

## System architecture

### Browser requests and service discovery

Nginx routes each hostname to a Java web application. The dotted arrow shows
how Nginx finds healthy instances through [Consul DNS](ops/compose/consul.json).
The ports inside the boxes identify the services. The [quick start](#start-the-full-stack)
lists the addresses available from the host.

```mermaid
flowchart TD
    Browser([Hotel staff browser]) -->|HTTP| Proxy["Nginx · 8080"]
    Proxy -.->|DNS| Consul["Consul · 8600"]

    Proxy -->|employees.localhost| Staff["employee-admin · 8082"]
    Proxy -->|attendance.localhost| Web["attendance-web · 8087"]
    Proxy -->|buildings.localhost| Hotels["building-admin · 8084"]

    Staff -->|Register or deactivate| Employees["employee-service · 8081"]
    Web -->|Clock in or out| Tracking["tracking-service · 8085"]
    Web -->|Schedules and history| Attendance["attendance-service · 8086"]
    Hotels -->|Register or deactivate| Buildings["building-service · 8083"]

    Employees --> StaffFile[("employees.json")]
    Buildings --> HotelFile[("buildings.json")]

    classDef gateway fill:#153f62,stroke:#092c49,color:#fff
    classDef web fill:#ffebdb,stroke:#b85738,color:#622911
    classDef api fill:#e0effc,stroke:#38729d,color:#103956
    classDef storage fill:#e7f2dd,stroke:#64894c,color:#234317
    class Proxy,Consul gateway
    class Staff,Web,Hotels web
    class Employees,Tracking,Attendance,Buildings api
    class StaffFile,HotelFile storage
```

The two directories also serve the attendance workflow. The web app lists
employees and hotels, tracking checks both registrations before publishing,
and attendance checks them when assigning a schedule. These internal HTTP
calls use Compose service names.

### From a click to a workday

Each click creates one event ID. Follow the left path to see where the punch
is saved. The right path shows how the browser checks the decision for that ID.

```mermaid
flowchart TD
    Web["attendance-web · 8087"] -->|POST /api/punches| Capture["tracking-service · 8085"]
    Capture -->|Save submission| Submissions[("submissions.sqlite")]
    Capture -->|Publish| Broker["ActiveMQ · 61616"]
    Broker -->|attendance.punches| Writer["storer"]
    Writer -->|Append by UTC day| Lake[("JSONL data lake")]
    Lake -->|Import in storage order| Decide["attendance-service · 8086"]
    Web -->|"GET /api/punches/{eventId}"| Decide
    Decide <-->|Schedules and decisions| Database[("schedules.sqlite")]

    classDef web fill:#ffebdb,stroke:#b85738,color:#622911
    classDef api fill:#e0effc,stroke:#38729d,color:#103956
    classDef storage fill:#e7f2dd,stroke:#64894c,color:#234317
    class Web web
    class Capture,Writer,Decide api
    class Submissions,Lake,Database storage
    style Broker fill:#153f62,stroke:#092c49,color:#fff
```

1. **Capture.** Tracking supplies the timestamp and building. A retry with the
   same ID reuses the saved submission. The browser receives `202 queued` once
   ActiveMQ confirms delivery to the queue.
2. **Archive.** The storer appends the event to `in/YYYYMM/DD.jsonl` or
   `out/YYYYMM/DD.jsonl` before committing its broker session. The queue holds
   messages while the storer is offline.
3. **Decide.** The [import worker](services/attendance-service/src/main/java/software/ulpgc/attendance/schedule/infrastructure/PunchImportWorker.java)
   waits two seconds between scans. Attendance checks the effective shift and
   commits the decision and import checkpoint together in SQLite.
4. **Confirm.** The browser polls [the punch result](#read-a-punch-result-and-current-presence).
   A decision of `accepted` updates presence. A `rejected` decision explains
   why the archived punch was excluded from worked time.

### Deployment and discovery

[Compose](compose.yaml) starts ActiveMQ. The [application overlay](compose.apps.yaml)
adds eight Java processes. The [discovery overlay](compose.discovery.yaml)
starts Nginx and a single Consul development agent. Consul checks each web port
every three seconds. [Nginx](ops/compose/nginx.conf) caches DNS answers for
two seconds. After a container restart, the route recovers when the service
passes its check and Nginx refreshes the address.

The local setup uses one broker, one archive writer and one attendance
database. Both the broker port and published web ports bind to loopback.
The Compose web routes use HTTP and a shared administration account.

[Compose startup order](https://docs.docker.com/compose/how-tos/startup-order) ·
[Consul service discovery](https://developer.hashicorp.com/consul/docs/discover/docker) ·
[Nginx upstream resolution](https://nginx.org/en/docs/http/ngx_http_upstream_module.html)

## Hexagonal architecture

The repository contains eight runnable applications and four shared libraries.
The Java entry points wire the adapters into the use cases. Domain code works
with Java values and application ports. HTTP, JSON, messaging and SQL stay in
the adapters.

| Module | Responsibility | Main classes |
| --- | --- | --- |
| [attendance-core](libraries/attendance-core) | Event identity, employee and building values, tracking types | `Employee`, `Building`, `TrackingEvent`, `CapturedPunch` |
| [directory-client](libraries/directory-client) | Look up registration status over HTTP | `HttpRegistrationLookup` |
| [employee-service](services/employee-service) | Register, list and deactivate employees | `EmployeeApi`, `EmployeeDirectory`, `JsonEmployeeRepository` |
| [building-service](services/building-service) | Maintain the hotel directory | `BuildingApi`, `BuildingDirectory`, `JsonBuildingRepository` |
| [employee-admin](apps/employee-admin) and [building-admin](apps/building-admin) | Launch the two directory pages | Each `Main` configures its own directory |
| [admin-web](libraries/admin-web) | Authenticate users, handle forms and call a directory | `AdminController`, `DirectoryClient`, `HttpDirectoryClient`, `AdminPage` |
| [tracking-service](services/tracking-service) | Validate registrations, handle retries and publish punches | `RegisterPresenceUseCase`, `SubmitWebPunch`, `ActiveMqEventPublisher` |
| [storer](services/storer) | Consume queued records and recover after storage failures | `RecoveringPunchStore`, `StorerConfiguration` |
| [punch-archive](libraries/punch-archive) | Read and append ordered daily files | `JsonlPunchStore`, `JsonlPunchReader` |
| [attendance-service](services/attendance-service) | Version schedules, evaluate punches and calculate totals | `ScheduleCatalog`, `AssignmentCatalog`, `EvaluatePunch`, `SummarizeWorkday` |
| [attendance-web](apps/attendance-web) | Serve HTML, CSS and JavaScript and forward protected requests | `AttendanceWebServer`, `HttpJsonClient`, `PunchSubmission` |

### Ports and adapters

The employee service uses Javalin to route HTTP requests to `EmployeeApi`.
`EmployeeDirectory` applies the registration and deactivation rules through an
`EmployeeRepository` port. `JsonEmployeeRepository` persists snapshots to a
local file. The application and domain do not depend on Javalin or Gson.

The CLI parses the input before calling the registration use case.

```text
Main
    -> SimulatedTrackingEventParser.parse(input)
    -> RegisterPresenceUseCase.execute(punch)
        -> RegistrationLookup.findStatus(employeeId)
        -> RegistrationLookup.findStatus(buildingId)
        -> EventPublisher.publish(punch)
```

`HttpRegistrationLookup` implements the lookup port for each API. It reads
the current registration status using an authenticated lookup by ID. The use
case publishes only when both registrations are active. Attendance decisions
are the responsibility of `EvaluatePunch` in the attendance service.

Each directory app has its own `Main`, which selects the directory and starts
`AdminApplication`. `AdminServer` handles local web authentication and
request workers. `AdminHandler` routes requests, `AdminForm` decodes forms,
and `AdminController` coordinates operations through `DirectoryClient`.
`HttpDirectoryClient` implements that port and sends the API token from Java.
`AdminPage` renders and escapes the HTML. JavaScript filters displayed rows.

Both directory forms work with JavaScript disabled. A failed registration
preserves the form fields and shows the directory's response.

### Browser updates

[AttendanceNotifications](apps/attendance-web/src/main/resources/attendance-web/attendance-notifications.js)
announces each accepted ID once. One subscriber refreshes the selected employee's
presence and another updates recent punches. The page releases both subscriptions
on page exit. Java decides whether a punch is accepted. JavaScript handles form
interaction, retries and rendering.

## HTTP contract

For direct PowerShell calls, start the modules separately on loopback.
Compose publishes the three browser interfaces and keeps the Java APIs
inside the application network.

The tables describe the Java APIs at their [local ports](#ports-and-credentials).
Use `Authorization: Bearer <token>` for the target service. For browser operations,
the web server authenticates the user and supplies the downstream token.
Web writes require `X-Attendance-Request: schedules`. The browser's JavaScript
adds this header. Use JSON for request bodies.

| Service | API credentials | Main routes |
| --- | --- | --- |
| Employee and building directories | Respective directory token | [Employees and buildings](#employees-and-buildings) |
| Tracking | Submission token | [Configuration and punches](#punch-submission) |
| Attendance | Attendance administrator token | [Schedules](#schedules-and-versions) · [Assignments](#assign-a-schedule-to-an-employee) · [Exceptions](#apply-a-schedule-exception-to-an-assigned-date) |
| Attendance | Attendance administrator token | [Decisions and presence](#read-a-punch-result-and-current-presence) · [History](#query-attendance-history) · [Justifications](#incidence-justifications) |

### Employees and buildings

| Method and path | Request | Success |
| --- | --- | --- |
| `POST /api/employees` | JSON with string fields `id` and `name` | `201` with the new record and a `Location` header |
| `GET /api/employees` | No body | `200` with all records, including inactive employees |
| `GET /api/employees/{id}` | No body | `200` with the requested record |
| `POST /api/employees/{id}/deactivate` | No body | `200` with the inactive record |

Example registration body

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
cannot be saved. These errors return a JSON `code` and `message`.

The JSON file is loaded at startup. Changes are written to a temporary file and
replace the previous snapshot atomically; the in-memory state changes only after
a successful write. Loading rejects invalid field types, incomplete records,
duplicate identifiers and deactivation dates before registration without
changing the file. Use one service instance per file on a filesystem that
supports atomic moves. The integration tests exercise the HTTP API and restart
it against the same temporary data file.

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

### Punch submission

Use the tracking token on port `8085`. `GET /api/punches/configuration` returns
the configured building ID. A punch submitted with
`POST /api/punches` uses one UUID per deliberate action.

```powershell
$token = Read-Host -MaskInput 'Tracking submission token'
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

### Schedules and versions

Use the attendance token on port `8086` for schedules, assignments, decisions,
history and justifications.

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

### Incidence justifications

The history API also returns a stable `incidenceRefs[].id` for each finding.
The protected `GET /api/incidences/{id}/justifications` lists its recorded
reasons. Posting to that route with a UUID `requestId` and a nonblank `reason`
adds a record with the authenticated actor and UTC time. Retrying the same
request returns the original record. The original finding and minute totals
remain in attendance history.

## Data model and persistence

| Owner | Storage | What a restart preserves |
| --- | --- | --- |
| Employee and building services | `employees.json`, `buildings.json` | Registration and deactivation timestamps |
| Tracking | `submissions.sqlite` | Original event, captured time and delivery state |
| ActiveMQ | `broker-data` volume | Persistent messages awaiting consumption |
| Storer | Daily JSONL files in the `lake` volume | Raw punches and their global storage sequence |
| Attendance | `schedules.sqlite` | Versions, assignments, exceptions, decisions, import checkpoint and justifications |

The storer mounts the lake for writing and the attendance importer reads it
through a read-only mount. Keep the matching SQLite database and archive together.
A backup of the raw punches alone cannot restore the schedules or justifications.

### Tracking event contract

```text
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

### JSONL data lake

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
java -jar services/storer/target/storer-1.0-SNAPSHOT-app.jar --read datalake
```

The command merges entries and exits in `storedSequence` order and prints
the complete records as JSONL. It runs without a broker connection. Reading
leaves files intact, skips an unterminated final fragment and leaves its repair
to the writer. Corrupt complete records produce a file and line error. If a
scan observes a sequence gap while files are changing, repeat the read.

<details>
<summary>Original semicolon-delimited text adapter</summary>

`FileEventStore` has moved to `storer`. `EventStore.save(event)` formats and
validates the event through `EventWriter` before opening the file. A root supplied as `new File("store")`
uses the current working directory and writes daily UTC files such as:

```text
store/2026/20261105.log
```

Each record retains the previous semicolon-separated order.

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

</details>

### Hotel schedules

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
mvn -pl services/attendance-service -am package
java -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar 2026-12-14
```

The command prints the scheduled intervals in UTC with their lengths.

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

```powershell
java -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar import services/attendance-service/data/schedules.sqlite datalake
```

For regular imports while the schedule API is running, append the data lake
path to the existing server arguments.

```powershell
java -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar serve 8086 services/attendance-service/data/schedules.sqlite datalake
```

The importer reads complete JSONL records in storage sequence order. A gap
pauses the import at the last consecutive record until the missing event
appears. SQLite keeps each event ID, relative file path, line number and
decision, including its reason or assigned period. When the importer restarts,
it checks the saved checkpoint and resumes after it. Use the same append-only
data lake with that database.

### Read a daily attendance summary

After importing punches, query a local work date using the same database.

```powershell
java -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar summary services/attendance-service/data/schedules.sqlite 2026-12-14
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

## Design contribution

### Justify an attendance incident

A supervisor may need to explain a late arrival while preserving the original
clock-in time. For example, an employee due at 08:00 arrives at 08:15 after
helping a guest. The supervisor can record that reason in **History**.
The employee still worked 465 of the scheduled 480 minutes if they left at 16:00.

1. The history response identifies each finding with a stable ID.
2. [JustifyIncidence](services/attendance-service/src/main/java/software/ulpgc/attendance/decision/application/usecases/JustifyIncidence.java)
   checks that the finding exists on the assigned workday.
3. [SqliteJustifications](services/attendance-service/src/main/java/software/ulpgc/attendance/schedule/infrastructure/adapters/output/SqliteJustifications.java)
   stores the request ID, reason, actor and UTC time. Retrying an identical request
   returns the saved record. Reusing the request ID with changed content causes a conflict.
4. Reopening the dialog shows the recorded reasons alongside the original incident.
   With the shared attendance token, the recorded actor is `attendance-admin`.

The application separates the audit trail from the calculation in
[SummarizeWorkday](services/attendance-service/src/main/java/software/ulpgc/attendance/decision/application/usecases/SummarizeWorkday.java).
A supervisor can explain a finding while preserving the evidence used to calculate it.

## Hotel demo

[AttendanceDemo.java](scripts/AttendanceDemo.java) prepares one hotel, three
fictional employees and their schedules. Choose a mode below. Both modes use
local files, independent of the named volumes in the full Compose stack.
Stop the stack first if it occupies the same ports.

### Replay 14 December 2026

This example requires Java and Maven only. Run these PowerShell commands in
the repository root. The generator needs a fresh directory. Reuse an existing
dataset by skipping the generation step. On Linux and macOS, use `:` as the
classpath separator in place of `;`.

```powershell
mvn -B package
$demoClasspath = 'services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar;services/employee-service/target/employee-service-1.0-SNAPSHOT-app.jar;services/building-service/target/building-service-1.0-SNAPSHOT-app.jar'
java --enable-native-access=ALL-UNNAMED -cp $demoClasspath scripts/AttendanceDemo.java historical target/demo-history
```

Import the eight archived punches and print the workday summary.

```powershell
java --enable-native-access=ALL-UNNAMED -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar import target/demo-history/schedules.sqlite target/demo-history/datalake
java --enable-native-access=ALL-UNNAMED -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar summary target/demo-history/schedules.sqlite 2026-12-14
```

| Employee | Schedule | Expected | Worked | Deviation |
| --- | --- | ---: | ---: | ---: |
| `employee-001` | Administration, 08:00–16:00 | 480 min | 465 min | −15 min |
| `employee-002` | Restaurant, 10:00–14:00 and 18:00–22:00 | 480 min | 465 min | −15 min |
| `employee-003` | Reception, 22:00–06:00 next day | 480 min | 480 min | 0 min |

Administration shows a late arrival. Restaurant shows an early departure.
Reception's exit on 15 December counts toward the shift on 14 December.
The report includes punches up to the current time. To see the complete totals,
run the summary after 06:00 Canary Islands time on 15 December 2026.
[AttendanceDemoSmoke](scripts/AttendanceDemoSmoke.java) uses a fixed clock
after that exit and checks all three totals on any date.

Repeat the import. The expected output is `Recorded punch decisions: 0`.
To inspect the same workday in a browser, use two PowerShell windows.
In the first window, choose a local API token and start the attendance service.

```powershell
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Attendance API token'
java --enable-native-access=ALL-UNNAMED -jar services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar serve 8086 target/demo-history/schedules.sqlite target/demo-history/datalake
```

In the second window, enter the same API token and choose a web password.

```powershell
$env:ATTENDANCE_ADMIN_TOKEN = Read-Host -MaskInput 'Same attendance API token'
$env:ATTENDANCE_ADMIN_WEB_PASSWORD = Read-Host -MaskInput 'Web password for admin'
java -jar apps/attendance-web/target/attendance-web-1.0-SNAPSHOT.jar http://127.0.0.1:8086 8087
```

Sign in as `admin` at [History](http://127.0.0.1:8087/history). Set both dates
to 14 December 2026 and select **Search history**. Choose **Incidents only**
to see the two employees with a deviation. Open the late arrival to
[record a justification](#justify-an-attendance-incident).

### Clock in and out today

Use this setup for real-time punches. The generated assignments cover yesterday
through seven days from today in `Atlantic/Canary`. Each dataset has an empty
archive and its own queue. The generated files assume port `61616` for ActiveMQ.

Prepare `.env` as shown in [Quick start](#start-the-full-stack). Run the following
commands once from the repository root in PowerShell.

```powershell
mvn -B package
$demoClasspath = 'services/attendance-service/target/attendance-service-1.0-SNAPSHOT.jar;services/employee-service/target/employee-service-1.0-SNAPSHOT-app.jar;services/building-service/target/building-service-1.0-SNAPSHOT-app.jar'
java --enable-native-access=ALL-UNNAMED -cp $demoClasspath scripts/AttendanceDemo.java live target/demo-live
docker compose up -d --wait broker
```

In IntelliJ, give each application its own run configuration. Use the repository
root as the working directory. Use the [ports and credentials](#ports-and-credentials)
table. For example, set `ATTENDANCE_ADMIN_TOKEN` in the employee process to
the value of `ATTENDANCE_EMPLOYEE_API_TOKEN` in `.env`. Use the building
token for the building process. The attendance API and web server share the
attendance token. Give the web app the browser password from `.env`. Start the modules in this order.

| Module | Program arguments |
| --- | --- |
| `employee-service` | `8081 target/demo-live/employees.json` |
| `building-service` | `8083 target/demo-live/buildings.json` |
| `storer` | `target/demo-live/storer.json` |
| `tracking-service` | `serve 8085 target/demo-live/tracking.json target/demo-live/submissions.sqlite` |
| `attendance-service` | `serve 8086 target/demo-live/schedules.sqlite target/demo-live/datalake` |
| `attendance-web` | `http://127.0.0.1:8086 8087` |

Choose an employee whose shift is active in Canary Islands time, then
[record a shift](#record-a-shift) at `hotel-001`.

| Employee | Working days | Local hours |
| --- | --- | --- |
| Avery Hall (`employee-001`) | Monday to Friday | 08:00–16:00 |
| Jamie Brooks (`employee-002`) | Daily | 10:00–14:00 and 18:00–22:00 |
| Robin Wells (`employee-003`) | Daily | 22:00–06:00 the following day |

Stop the Java processes before running `docker compose stop broker`.
The generator requires a new directory. Choose a new path for another
run and adjust the arguments above. `mvn clean` removes the generated data
under `target/`, including any punches and justifications added there.

## Verification

[GitHub Actions](.github/workflows/ci.yml) runs the following checks on
pushes and pull requests to `master`. Run the Maven build before using the scripts.

| Check | Command | Evidence |
| --- | --- | --- |
| Java modules | `mvn clean verify` | Domain rules, HTTP contracts, persistence and recovery |
| Fixture generator | `java --enable-native-access=ALL-UNNAMED -cp $demoClasspath scripts/AttendanceDemoSmoke.java` | Eight repeatable punches, assignment dates, daily totals and safe retries |
| Broker pipeline | `java -cp services/storer/target/storer-1.0-SNAPSHOT-app.jar scripts/AttendancePipelineSmoke.java` | Real message delivery, restart and presence |
| Full deployment on Linux | `bash scripts/ComposeSmoke.sh` | Authentication, saved records, Consul withdrawal and Nginx recovery |

Use the [demo classpath](#replay-14-december-2026) in PowerShell. The last two
checks require Docker. The Compose script also uses Bash, curl and Linux
`/proc`. Both checks create isolated Compose projects.

### Manual verification

Use the full stack for registration and real-time checks. Run the overnight
and justification checks on the historical dataset in a separate session.

| Check | Action | Expected result |
| --- | --- | --- |
| Registration | Register `employee-001` twice on an empty stack | The first registration remains visible and the second reports a duplicate |
| Assignment | Open **View calendar** for the selected date | The hotel and periods match the assigned version |
| Clock in | Record an entry during an assigned period and refresh presence | **Punch accepted** and **Present** |
| Duplicate | Clock in again during the same open period | The second entry is rejected and the original entry stays open |
| Clock out | Record an exit after the entry and open **History** | The closed period contributes elapsed minutes |
| Overnight shift | Replay the historical demo and filter by `employee-003` on 14 December | 480 worked minutes, including the next morning's exit |
| Justification | Save a reason for the late arrival, then reload the historical day | The reason persists and the total stays at 465 minutes |
| Restart | Save a punch on the full stack, run `docker compose @stack down`, start the stack again and reopen **History** | The same employee, assignment and punch appear after signing back in |

<details>
<summary>What the broker pipeline checks</summary>

The check launches an isolated Compose project on a temporary port, registers
a fictional employee and hotel, queues an entry and an exit, and checks that
an unknown employee is rejected. It replaces the broker container with the
same message volume, starts the storer and reads both archived punches in
order. It submits a third punch through the web server with the storer
stopped and verifies that the decision is pending. It retries the same ID
after restarting tracking, checks that the archive contains one copy, and
verifies that attendance accepts the punch and reports the employee present.
After the check, diagnostics and JSONL fixtures remain under
`target/pipeline-*`.

</details>
