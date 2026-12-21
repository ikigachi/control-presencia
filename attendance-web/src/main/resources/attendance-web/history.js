import { addDays, byId, calendarDate, element, request } from "./web.js";

const filters = byId("history-filters");
const results = byId("history-results");
const feedback = byId("history-feedback");
const utc = new Intl.DateTimeFormat("en-GB", { timeZone: "UTC", dateStyle: "medium", timeStyle: "short" });
const days = new Intl.DateTimeFormat("en-GB", { timeZone: "UTC", dateStyle: "long" });
const statuses = {
    UPCOMING: "Upcoming", AWAITING_ENTRY: "Awaiting entry", OPEN: "Open", PENDING_EXIT: "Pending exit",
    CLOSED: "Closed", ABSENT: "Absent", MISSING_EXIT: "Missing exit"
};
const incidences = {
    LATE_ARRIVAL: "Late arrival", EARLY_DEPARTURE: "Early departure", ABSENCE: "Absence", MISSING_EXIT: "Missing exit"
};
let search = 0;

function metric(title, minutes, signed = false) {
    const item = element("div", "history-metric");
    const value = signed && minutes > 0 ? `+${minutes}` : String(minutes);
    item.append(element("dt", "", title), element("dd", "", `${value} min`));
    return item;
}

function punch(label, value) {
    const item = element("div");
    item.append(element("dt", "", label), element("dd", "", value ? utc.format(new Date(value.occurredAt)) : "—"));
    return item;
}

function periodCard(period) {
    const card = element("section", "history-period");
    const heading = element("h3", "", `${utc.format(new Date(period.startsAt))} – ${utc.format(new Date(period.endsAt))} UTC`);
    const punches = element("dl", "history-totals");
    punches.append(punch("Clock in", period.entry), punch("Clock out", period.exit));
    card.append(heading, element("p", "subtle", statuses[period.status] || period.status), punches);
    if (period.incidences.length) {
        const notices = element("ul", "incidence-list");
        period.incidences.forEach(value => notices.append(element("li", "incidence", incidences[value] || value)));
        card.append(notices);
    }
    return card;
}

function dayCard(day) {
    const card = element("article", "schedule-panel history-day");
    const header = element("header", "section-heading");
    header.append(element("h2", "", day.employee), element("span", "subtle", days.format(new Date(day.workDate))));
    const totals = element("dl", "history-totals");
    totals.append(metric("Expected", day.expectedMinutes), metric("Worked", day.workedMinutes),
        metric("Deviation", day.deviationMinutes, true));
    card.append(header, element("p", "subtle", `${day.building} · Schedule v${day.scheduleVersion}${day.provisional ? " · Provisional" : ""}`), totals);
    if (day.periods.length)
        card.append(...day.periods.map(periodCard));
    else
        card.append(element("p", "subtle", "No working periods."));
    return card;
}

async function loadHistory(event) {
    event?.preventDefault();
    const current = ++search;
    const data = new FormData(filters);
    const query = new URLSearchParams({ from: data.get("from"), to: data.get("to") });
    const employee = data.get("employee").trim();
    if (employee)
        query.set("employee", employee);
    if (data.has("incidentsOnly"))
        query.set("incidentsOnly", "true");
    results.replaceChildren();
    feedback.hidden = false;
    feedback.textContent = "Loading attendance history…";
    try {
        const records = await request(`/api/attendance?${query}`);
        if (current !== search)
            return;
        results.replaceChildren(...records.map(dayCard));
        feedback.hidden = records.length > 0;
        feedback.textContent = "No attendance records match these filters.";
    } catch (failure) {
        if (current === search)
            feedback.textContent = failure.message || "Attendance history is unavailable.";
    }
}

const today = calendarDate();
filters.elements.from.value = addDays(new Date(today), -6).toISOString().slice(0, 10);
filters.elements.to.value = today;
filters.addEventListener("submit", loadHistory);
loadHistory();
