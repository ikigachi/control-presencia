import { addDays, byId, calendarDate, element, post, request } from "./web.js";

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
const justificationDialog = byId("justification-dialog");
const reason = byId("justification-reason");
const save = byId("save-justification");
const close = byId("close-justifications");
const audit = byId("justification-list");
const error = byId("justification-error");
let selectedFinding;
let draft;
let reading = 0;
let saving = false;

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
        period.incidences.forEach(value => {
            const finding = period.incidenceRefs?.find(item => item.kind === value);
            const label = incidences[value] || value;
            const entry = element("li");
            if (finding) {
                const button = element("button", "incidence", label);
                button.type = "button";
                button.title = "View or add a justification";
                button.addEventListener("click", () => openJustifications(finding.id, label));
                entry.append(button);
            } else {
                entry.append(element("span", "incidence", label));
            }
            notices.append(entry);
        });
        card.append(notices);
    }
    return card;
}

function justificationPath() {
    return `/api/incidences/${encodeURIComponent(selectedFinding)}/justifications`;
}

function renderAudit(entry) {
    const item = element("li");
    item.dataset.request = entry.requestId;
    item.append(element("strong", "", entry.reason), element("span", "subtle",
        `${entry.actor} · ${utc.format(new Date(entry.recordedAt))} UTC`));
    return item;
}

async function openJustifications(id, label) {
    selectedFinding = id;
    const load = ++reading;
    reason.value = draft?.incidence === id ? draft.reason : "";
    error.hidden = true;
    audit.replaceChildren();
    const status = byId("justification-status");
    status.textContent = "Loading justifications…";
    byId("justification-incidence").textContent = label;
    save.disabled = true;
    justificationDialog.showModal();
    try {
        const entries = await request(justificationPath());
        if (load !== reading || !justificationDialog.open)
            return;
        audit.replaceChildren(...entries.map(renderAudit));
        status.textContent = entries.length ? "" : "No justifications recorded.";
    } catch (failure) {
        if (load === reading && justificationDialog.open)
            status.textContent = failure.message;
    } finally {
        if (load === reading && justificationDialog.open)
            save.disabled = false;
    }
}

async function addJustification(event) {
    event.preventDefault();
    if (save.disabled)
        return;
    if (draft?.incidence !== selectedFinding || draft.reason !== reason.value)
        draft = { incidence: selectedFinding, requestId: crypto.randomUUID(), reason: reason.value };
    saving = true;
    reason.disabled = save.disabled = close.disabled = true;
    error.hidden = true;
    try {
        const entry = await post(justificationPath(), { requestId: draft.requestId, reason: draft.reason });
        if (![...audit.children].some(item => item.dataset.request === entry.requestId))
            audit.append(renderAudit(entry));
        reason.value = "";
        draft = null;
        byId("justification-status").textContent = "Justification saved.";
    } catch (failure) {
        error.textContent = failure.message;
        error.hidden = false;
    } finally {
        saving = false;
        reason.disabled = save.disabled = close.disabled = false;
    }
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
byId("justification-form").addEventListener("submit", addJustification);
close.addEventListener("click", () => justificationDialog.close());
justificationDialog.addEventListener("cancel", event => { if (saving) event.preventDefault(); });
loadHistory();
