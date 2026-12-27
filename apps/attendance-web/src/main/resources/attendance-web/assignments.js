import { addDays, byId, calendarDate, element, periodEditor, post, request } from "./web.js";

const filters = byId("assignment-filters");
const feedback = byId("assignment-feedback");
const assignmentDialog = byId("assignment-dialog");
const assignmentForm = byId("assignment-form");
const saveAssignment = byId("save-assignment");
const calendar = byId("assigned-calendar");
const workdayForm = byId("workday-form");
const dateField = byId("workday-date");
const workdayFeedback = byId("workday-feedback");
const workdayPeriods = byId("workday-periods");
const addException = byId("new-exception");
const exceptionDialog = byId("exception-dialog");
const exceptionForm = byId("exception-form");
const saveException = byId("save-exception");
const replacement = byId("replacement-fieldset");
const editor = periodEditor(byId("replacement-periods"), byId("add-replacement-period"));
const versions = new Map();
let assignment;
let workday;
let optionLoad = 0;
let assignmentSearch = 0;
let workdayRead = 0;

const field = (form, name) => form.elements.namedItem(name);
const versionKey = (id, version) => `${id}:${version}`;
const assignedVersion = value => versions.get(versionKey(value.scheduleId, value.scheduleVersion));
const assignmentPath = value => `/api/assignments/${encodeURIComponent(value.id)}`;

function rememberVersions(schedules) {
    schedules.forEach(schedule => versions.set(versionKey(schedule.id, schedule.version), schedule));
}

function selectOptions(select, placeholder, options) {
    select.replaceChildren(new Option(placeholder, ""), ...options.map(([id, label]) => new Option(label, id)));
}

function activeOptions(entries) {
    return entries.filter(entry => entry.active)
        .sort((first, second) => first.name.localeCompare(second.name, "en"))
        .map(entry => [entry.id, `${entry.name} (${entry.id})`]);
}

function message(id, text = "") {
    const target = byId(id);
    target.textContent = text;
    target.hidden = !text;
}

function formBusy(form, button, saving, label) {
    form.querySelectorAll("input, select, button").forEach(control => control.disabled = saving);
    form.closest("dialog").dataset.saving = String(saving);
    button.textContent = saving ? "Saving…" : label;
}

function wireDialog(dialog) {
    dialog.querySelectorAll("[data-close-dialog]").forEach(button => button.addEventListener("click", () => dialog.close()));
    dialog.addEventListener("cancel", event => {
        if (dialog.dataset.saving === "true")
            event.preventDefault();
    });
}

async function openAssignment() {
    const loading = ++optionLoad;
    assignmentForm.reset();
    field(assignmentForm, "from").value = calendarDate();
    field(assignmentForm, "to").value = calendarDate();
    saveAssignment.disabled = true;
    const employee = field(assignmentForm, "employee");
    const building = field(assignmentForm, "building");
    const version = field(assignmentForm, "version");
    [employee, building, version].forEach(select => selectOptions(select, "Loading…", []));
    message("assignment-error");
    assignmentDialog.showModal();
    try {
        const [employees, buildings, schedules] = await Promise.all([
            request("/api/employees"), request("/api/buildings"), request("/api/schedules")
        ]);
        if (loading !== optionLoad || !assignmentDialog.open)
            return;
        const employeeOptions = activeOptions(employees);
        const buildingOptions = activeOptions(buildings);
        rememberVersions(schedules);
        schedules.sort((first, second) => first.name.localeCompare(second.name, "en") || second.version - first.version);
        selectOptions(employee, "Select an employee", employeeOptions);
        selectOptions(building, "Select a hotel", buildingOptions);
        selectOptions(version, "Select a schedule version", schedules.map(schedule => [
            versionKey(schedule.id, schedule.version), `${schedule.name} · v${schedule.version} · ${schedule.zone}`
        ]));
        if (!employeeOptions.length || !buildingOptions.length || !schedules.length) {
            message("assignment-error", "An active employee, an active hotel and a schedule are required.");
        } else {
            saveAssignment.disabled = false;
        }
    } catch (failure) {
        if (loading === optionLoad && assignmentDialog.open) {
            [employee, building, version].forEach(select => selectOptions(select, "Unavailable", []));
            message("assignment-error", failure.message);
        }
    }
}

function showAssignments(values) {
    const table = byId("assignment-table");
    const rows = values.map(value => {
        const row = element("tr");
        const schedule = assignedVersion(value);
        const summary = element("th", "", `${schedule?.name || value.scheduleId} · v${value.scheduleVersion}`);
        summary.scope = "row";
        const button = element("button", "secondary-button", "View calendar");
        button.type = "button";
        button.addEventListener("click", () => openCalendar(value));
        const action = element("td");
        action.append(button);
        row.append(summary, element("td", "", value.building),
            element("td", "", `${value.from} – ${value.to}`), action);
        return row;
    });
    byId("assignment-rows").replaceChildren(...rows);
    table.hidden = rows.length === 0;
}

async function findAssignments(event) {
    event.preventDefault();
    const search = ++assignmentSearch;
    const params = new URLSearchParams(new FormData(filters));
    params.set("employee", params.get("employee").trim());
    closeCalendar();
    showAssignments([]);
    feedback.textContent = "Loading assignments…";
    try {
        const [values, schedules] = await Promise.all([request(`/api/assignments?${params}`), request("/api/schedules")]);
        if (search !== assignmentSearch)
            return;
        rememberVersions(schedules);
        showAssignments(values);
        feedback.textContent = values.length ? "" : "No assignments for these dates.";
    } catch (failure) {
        if (search === assignmentSearch)
            feedback.textContent = failure.message;
    }
}

async function createAssignment(event) {
    event.preventDefault();
    if (saveAssignment.disabled)
        return;
    const { employee, building, version, from, to } = Object.fromEntries(new FormData(assignmentForm));
    const [scheduleId, scheduleVersion] = version.split(":");
    formBusy(assignmentForm, saveAssignment, true, "Assign schedule");
    message("assignment-error");
    try {
        const saved = await post("/api/assignments", {
            employee, building, scheduleId, scheduleVersion: Number(scheduleVersion), from, to
        });
        assignmentSearch++;
        assignmentDialog.close();
        field(filters, "employee").value = saved.employee;
        field(filters, "from").value = saved.from;
        field(filters, "to").value = saved.to;
        showAssignments([saved]);
        feedback.textContent = "Schedule assigned.";
        openCalendar(saved);
    } catch (failure) {
        message("assignment-error", failure.message);
    } finally {
        formBusy(assignmentForm, saveAssignment, false, "Assign schedule");
    }
}

function closeCalendar() {
    workdayRead++;
    workday = null;
    calendar.hidden = true;
}

function openCalendar(value) {
    assignment = value;
    const schedule = assignedVersion(value);
    const zone = schedule?.zone || "UTC";
    let today;
    try {
        today = calendarDate(zone);
    } catch (error) {
        if (!(error instanceof RangeError))
            throw error;
        today = calendarDate("UTC");
    }
    dateField.min = value.from;
    dateField.max = value.to;
    dateField.value = today >= value.from && today <= value.to ? today : value.from;
    byId("calendar-assignment").textContent = `${value.employee} · ${value.building} · ${schedule?.name || "Schedule"} · v${value.scheduleVersion}`;
    calendar.hidden = false;
    loadWorkday();
}

function displayWorkday(value, selected) {
    let zone = assignedVersion(selected)?.zone || "UTC";
    const format = timeZone => new Intl.DateTimeFormat("en-GB", { timeZone, dateStyle: "medium", timeStyle: "short" });
    let formatter;
    try {
        formatter = format(zone);
    } catch (error) {
        if (!(error instanceof RangeError))
            throw error;
        zone = "UTC";
        formatter = format(zone);
    }
    const periods = value.periods.map(period => element("li", "shift",
        `${formatter.format(new Date(period.start))} – ${formatter.format(new Date(period.end))}`));
    workdayPeriods.replaceChildren(...periods);
    const detail = value.periods.length ? zone : "No working periods";
    workdayFeedback.textContent = `Expected ${value.expectedMinutes} minutes · ${detail}${value.exceptionId ? " · Exception applied" : ""}`;
}

function clearWorkday() {
    workdayRead++;
    workday = null;
    addException.disabled = true;
    workdayPeriods.replaceChildren();
    workdayFeedback.textContent = "";
}

async function loadWorkday() {
    clearWorkday();
    const read = workdayRead;
    const selected = assignment;
    const params = new URLSearchParams(new FormData(workdayForm));
    workdayFeedback.textContent = "Loading workday…";
    try {
        const result = await request(`${assignmentPath(selected)}/workday?${params}`);
        if (read !== workdayRead)
            return;
        displayWorkday(result, selected);
        workday = result;
        addException.disabled = false;
    } catch (failure) {
        if (read === workdayRead)
            workdayFeedback.textContent = failure.message;
    }
}

function changeExceptionKind() {
    const replacing = field(exceptionForm, "kind").value === "REPLACEMENT";
    replacement.hidden = !replacing;
    replacement.disabled = !replacing;
}

function openException() {
    exceptionForm.reset();
    editor.reset();
    changeExceptionKind();
    message("exception-error");
    byId("exception-date").textContent = workday.date;
    exceptionDialog.showModal();
}

async function createException(event) {
    event.preventDefault();
    if (saveException.disabled)
        return;
    const kind = field(exceptionForm, "kind").value;
    const definition = { date: workday.date, kind };
    if (kind === "REPLACEMENT")
        definition.periods = editor.values();
    formBusy(exceptionForm, saveException, true, "Save exception");
    message("exception-error");
    try {
        await post(`${assignmentPath(assignment)}/exceptions`, definition);
        exceptionDialog.close();
        await loadWorkday();
    } catch (failure) {
        message("exception-error", failure.message);
    } finally {
        formBusy(exceptionForm, saveException, false, "Save exception");
        editor.updateRemoveButtons();
    }
}

const today = calendarDate();
field(filters, "from").value = today;
field(filters, "to").value = addDays(new Date(today), 6).toISOString().slice(0, 10);
wireDialog(assignmentDialog);
wireDialog(exceptionDialog);
byId("new-assignment").addEventListener("click", openAssignment);
filters.addEventListener("submit", findAssignments);
assignmentForm.addEventListener("submit", createAssignment);
dateField.addEventListener("change", clearWorkday);
workdayForm.addEventListener("submit", event => { event.preventDefault(); loadWorkday(); });
addException.addEventListener("click", openException);
field(exceptionForm, "kind").addEventListener("change", changeExceptionKind);
exceptionForm.addEventListener("submit", createException);
