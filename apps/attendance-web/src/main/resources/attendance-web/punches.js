import { AttendanceNotifications } from "./attendance-notifications.js";
import { PunchSubmission } from "./punch-submission.js";
import { byId, element, request } from "./web.js";

const employee = byId("punch-employee");
const clockIn = byId("clock-in");
const clockOut = byId("clock-out");
const refresh = byId("refresh-result");
const retry = byId("retry-punch");
const refreshPresence = byId("refresh-presence");
const reloadCapture = byId("reload-capture");
const recent = byId("recent-punches");
const zone = "Atlantic/Canary";
const timeFormat = new Intl.DateTimeFormat("en-GB", { timeZone: zone, timeStyle: "medium" });
const dateFormat = new Intl.DateTimeFormat("en-GB", { timeZone: zone, dateStyle: "full" });
const statusNames = {
    OFF_DUTY: "Off duty",
    AWAITING_ENTRY: "Awaiting entry",
    PRESENT: "Present",
    PENDING_EXIT: "Pending exit"
};
const submissions = new PunchSubmission();
const notifications = new AttendanceNotifications();
let listeners = [];
let captureReady = false;
let employeeOptions = false;
let busy = false;
let presenceRead = 0;

function message(id, text = "") {
    const node = byId(id);
    node.textContent = text;
    node.hidden = !text;
}

function updateClock() {
    const now = new Date();
    const clock = byId("clock-time");
    clock.dateTime = now.toISOString();
    clock.textContent = timeFormat.format(now);
    byId("clock-date").textContent = `${dateFormat.format(now)} · ${zone}`;
}

function updateControls() {
    const current = submissions.current;
    clockIn.disabled = clockOut.disabled = busy || Boolean(current) || !captureReady || !employee.value;
    employee.disabled = busy || Boolean(current) || !employeeOptions;
    refresh.disabled = retry.disabled = busy;
    refresh.hidden = !current || busy;
    retry.hidden = !current || current.queued || busy;
    refreshPresence.disabled = !employee.value;
}

function showResult(title, detail, eventId, state = "") {
    byId("result-state").textContent = title;
    byId("punch-result").dataset.state = state;
    message("result-detail", detail);
    message("result-event", eventId);
    updateControls();
}

function showOutstanding(detail) {
    const current = submissions.current;
    showResult(current.queued ? "Confirmation pending" : "Delivery unconfirmed", detail, current.eventId);
}

async function loadCapture() {
    reloadCapture.hidden = true;
    captureReady = false;
    updateControls();
    message("capture-feedback", "Loading capture settings…");
    const [directory, configuration] = await Promise.allSettled([
        request("/api/employees"), request("/api/punches/configuration")
    ]);
    const options = directory.status === "fulfilled" ? directory.value
        .filter(record => record.active)
        .sort((first, second) => first.name.localeCompare(second.name, "en")) : [];
    const selected = submissions.current?.employee || employee.value;
    employee.replaceChildren(new Option("Select an employee", ""),
        ...options.map(record => new Option(`${record.name} (${record.id})`, record.id)));
    if (submissions.current && !options.some(record => record.id === selected))
        employee.append(new Option(selected, selected));
    employee.value = selected;
    employeeOptions = options.length > 0;
    captureReady = configuration.status === "fulfilled" && Boolean(configuration.value.building);
    byId("hotel").textContent = captureReady ? `Hotel · ${configuration.value.building}` : "Hotel unavailable";
    const notices = [];
    if (!captureReady)
        notices.push(configuration.reason?.message || "The tracking device is unavailable.");
    if (directory.status === "rejected")
        notices.push(directory.reason.message);
    else if (!options.length)
        notices.push("No active employees are registered.");
    message("capture-feedback", notices.join(" "));
    reloadCapture.hidden = notices.length === 0;
    updateControls();
    loadPresence();
}

async function loadPresence() {
    const selected = employee.value;
    const read = ++presenceRead;
    const display = byId("presence-state");
    display.dataset.state = "";
    message("presence-detail");
    updateControls();
    if (!selected) {
        display.textContent = "Select an employee";
        return;
    }
    display.textContent = "Checking presence…";
    try {
        const presence = await request(`/api/presence/${encodeURIComponent(selected)}`);
        if (read !== presenceRead)
            return;
        display.textContent = statusNames[presence.state] || "Unknown";
        display.dataset.state = presence.state;
        message("presence-detail", [presence.building, presence.workDate].filter(Boolean).join(" · "));
    } catch (failure) {
        if (read === presenceRead) {
            display.textContent = "Presence unavailable";
            message("presence-detail", failure.message);
        }
    }
}

function recordRecent(result) {
    const item = element("li");
    item.append(element("strong", "", result.type === "in" ? "Clock in accepted" : "Clock out accepted"),
        element("span", "subtle", `${result.employee} · ${timeFormat.format(new Date(result.occurredAt))}`));
    recent.prepend(item);
    if (recent.children.length > 6)
        recent.lastElementChild.remove();
    recent.hidden = false;
    byId("recent-empty").hidden = true;
}

function showDecision(result) {
    const accepted = result.status === "accepted";
    const detail = accepted
        ? [result.lateArrival && "Late arrival", result.earlyDeparture && "Early departure",
            result.missingExitFor && "Previous exit missing"].filter(Boolean).join(" · ")
        : result.reason?.toLowerCase().replaceAll("_", " ");
    showResult(accepted ? "Punch accepted" : "Punch rejected", detail, result.eventId, result.status);
    notifications.notify(result);
}

async function checkResult(polling) {
    const result = await (polling ? submissions.waitForResult() : submissions.result());
    if (result)
        showDecision(result);
    else
        showOutstanding(polling ? "Refresh later to check for a decision." : "Attendance has not recorded a decision yet.");
}

async function send(punch) {
    if (busy)
        return;
    busy = true;
    showResult("Sending punch…", "", punch.eventId);
    try {
        await submissions.send(punch);
    } catch (failure) {
        busy = false;
        if (submissions.current)
            showOutstanding(failure.message);
        else
            showResult("Punch not submitted", failure.message, punch.eventId, "rejected");
        return;
    }
    showResult("Waiting for confirmation…", "ActiveMQ queued the punch.", punch.eventId);
    try {
        await checkResult(true);
    } catch (failure) {
        showOutstanding(`Result unavailable. ${failure.message}`);
    } finally {
        busy = false;
        updateControls();
    }
}

async function refreshResult() {
    if (busy || !submissions.current)
        return;
    busy = true;
    showOutstanding("Checking the result…");
    try {
        await checkResult(false);
    } catch (failure) {
        showOutstanding(`Result unavailable. ${failure.message}`);
    } finally {
        busy = false;
        updateControls();
    }
}

function newPunch(type) {
    if (busy || submissions.current || !captureReady || !employee.value)
        return;
    send({ eventId: crypto.randomUUID(), employee: employee.value, type });
}

function subscribeViews() {
    if (listeners.length)
        return;
    listeners = [notifications.subscribe(result => {
        if (result.employee === employee.value)
            loadPresence();
    }), notifications.subscribe(recordRecent)];
}

window.addEventListener("pagehide", () => {
    listeners.forEach(unsubscribe => unsubscribe());
    listeners = [];
});
window.addEventListener("pageshow", subscribeViews);
employee.addEventListener("change", loadPresence);
refreshPresence.addEventListener("click", loadPresence);
clockIn.addEventListener("click", () => newPunch("in"));
clockOut.addEventListener("click", () => newPunch("out"));
refresh.addEventListener("click", refreshResult);
retry.addEventListener("click", () => {
    if (submissions.current && !submissions.current.queued)
        send(submissions.current);
});
reloadCapture.addEventListener("click", loadCapture);
subscribeViews();
if (submissions.current)
    showOutstanding("Refresh the result to resume this punch.");
updateClock();
setInterval(updateClock, 1000);
loadCapture();
