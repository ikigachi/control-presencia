import { addDays, byId, calendarDate, element, periodEditor, post, request } from "./web.js";

const weekdays = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];
const weekDays = byId("week-days");
const rows = byId("schedule-rows");
const table = byId("table-scroll");
const state = byId("load-state");
const retry = byId("retry");
const createButton = byId("new-schedule");
const dialog = byId("schedule-dialog");
const form = byId("schedule-form");
const periods = periodEditor(byId("periods"), byId("add-period"));
const error = byId("form-error");
const success = byId("success-message");
const save = byId("save-schedule");
const dayFormat = new Intl.DateTimeFormat("en-US", { weekday: "short", timeZone: "UTC" });
const dateFormat = new Intl.DateTimeFormat("en-US", { month: "short", day: "numeric", timeZone: "UTC" });
const weekFormat = new Intl.DateTimeFormat("en-US", { month: "short", day: "numeric", year: "numeric", timeZone: "UTC" });
const scheduleKinds = ["CONTINUOUS", "SPLIT", "OVERNIGHT"];
const scheduleIcons = { CONTINUOUS: "briefcase", SPLIT: "restaurant", OVERNIGHT: "bell" };
const latest = new Map();
let monday = currentMonday();

function currentMonday() {
    const date = new Date(calendarDate());
    return addDays(date, -((date.getUTCDay() + 6) % 7));
}

function icon(name) {
    const namespace = "http://www.w3.org/2000/svg";
    const image = document.createElementNS(namespace, "svg");
    const reference = document.createElementNS(namespace, "use");
    image.setAttribute("aria-hidden", "true");
    reference.setAttribute("href", `/icons.svg#${name}`);
    image.append(reference);
    return image;
}

function renderDates() {
    byId("week-range").textContent = weekFormat.formatRange(monday, addDays(monday, 6));
    const heading = weekDays.firstElementChild;
    weekDays.replaceChildren(heading);
    weekdays.forEach((_, offset) => {
        const date = addDays(monday, offset);
        const day = element("th", "", dayFormat.format(date));
        day.scope = "col";
        day.append(element("span", "day-date", dateFormat.format(date)));
        weekDays.append(day);
    });
}

function renderSchedule(schedule) {
    const row = element("tr");
    const heading = element("th");
    heading.scope = "row";
    const title = element("span", "schedule-title");
    title.append(icon(scheduleIcons[schedule.kind] || "calendar"), element("span", "", schedule.name));
    heading.append(title, element("span", "schedule-zone", schedule.zone));
    row.append(heading);

    weekdays.forEach(day => {
        const cell = element("td");
        if (schedule.workingDays.includes(day)) {
            const stack = element("div", "period-stack");
            schedule.periods.forEach(({ start, end, endDayOffset }) => {
                const shift = element("span", schedule.kind === "SPLIT" ? "shift split" : "shift");
                shift.append(element("span", "", `${start}–${end}`));
                if (endDayOffset === 1)
                    shift.append(element("span", "shift-next-day", "Next day"));
                stack.append(shift);
            });
            cell.append(stack);
        }
        row.append(cell);
    });
    return row;
}

function remember(schedule) {
    const current = latest.get(schedule.id);
    if (!current || current.version < schedule.version)
        latest.set(schedule.id, schedule);
}

function renderSchedules() {
    const schedules = [...latest.values()].sort((first, second) =>
        scheduleKinds.indexOf(first.kind) - scheduleKinds.indexOf(second.kind)
        || first.name.localeCompare(second.name, "en"));
    rows.replaceChildren(...schedules.map(renderSchedule));
    table.hidden = schedules.length === 0;
    state.hidden = schedules.length > 0;
    state.textContent = "No schedules yet. Use New schedule to create one.";
}

async function loadSchedules() {
    createButton.disabled = true;
    retry.hidden = true;
    state.hidden = false;
    state.textContent = "Loading schedules…";
    try {
        const schedules = await request("/api/schedules");
        latest.clear();
        schedules.forEach(remember);
        renderSchedules();
        createButton.disabled = false;
    } catch (failure) {
        state.textContent = failure.message || "Could not load schedules.";
        retry.hidden = false;
    }
}

function openForm() {
    form.reset();
    periods.reset();
    error.hidden = true;
    success.hidden = true;
    dialog.showModal();
}

function busy(saving) {
    form.querySelectorAll("input, button").forEach(control => control.disabled = saving);
    if (!saving)
        periods.updateRemoveButtons();
    save.textContent = saving ? "Creating…" : "Create schedule";
}

async function createSchedule(event) {
    event.preventDefault();
    if (save.disabled)
        return;
    const entries = new FormData(form);
    const definition = {
        name: entries.get("name").trim(),
        zone: entries.get("zone").trim(),
        workingDays: entries.getAll("workingDay"),
        periods: periods.values()
    };
    error.hidden = true;
    busy(true);
    try {
        const created = await post("/api/schedules", definition);
        remember(created);
        renderSchedules();
        success.textContent = `${created.name} was created.`;
        success.hidden = false;
        dialog.close();
    } catch (failure) {
        error.textContent = failure.message || "Could not create the schedule.";
        error.hidden = false;
    } finally {
        busy(false);
    }
}

byId("previous-week").addEventListener("click", () => { monday = addDays(monday, -7); renderDates(); });
byId("next-week").addEventListener("click", () => { monday = addDays(monday, 7); renderDates(); });
byId("close-dialog").addEventListener("click", () => dialog.close());
byId("cancel").addEventListener("click", () => dialog.close());
dialog.addEventListener("cancel", event => { if (save.disabled) event.preventDefault(); });
form.addEventListener("submit", createSchedule);
createButton.addEventListener("click", openForm);
retry.addEventListener("click", loadSchedules);
renderDates();
loadSchedules();
