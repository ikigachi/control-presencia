export const byId = id => document.getElementById(id);

export function element(tag, style = "", label = "") {
    const node = document.createElement(tag);
    node.className = style;
    node.textContent = label;
    return node;
}

export function calendarDate(zone = "Atlantic/Canary") {
    const fields = Object.fromEntries(new Intl.DateTimeFormat("en-US", {
        timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit"
    }).formatToParts(new Date()).map(({ type, value }) => [type, value]));
    return `${fields.year}-${fields.month}-${fields.day}`;
}

export function addDays(date, offset) {
    const next = new Date(date);
    next.setUTCDate(next.getUTCDate() + offset);
    return next;
}

export class RequestError extends Error {
    constructor(response, body) {
        super(body?.message || (typeof body === "string" && body) || "The request failed.");
        this.status = response.status;
        this.code = body?.code;
    }
}

export async function request(path, options) {
    const response = await fetch(path, options);
    if (!response.ok) {
        const contentType = response.headers.get("Content-Type") || "";
        const body = contentType.includes("application/json") ? await response.json() : await response.text();
        throw new RequestError(response, body);
    }
    return response.json();
}

export function post(path, definition) {
    return request(path, {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Attendance-Request": "schedules" },
        body: JSON.stringify(definition)
    });
}

export function periodEditor(container, addButton) {
    const fields = () => [...container.children];

    function updateRemoveButtons() {
        fields().forEach((row, index, rows) => {
            const button = row.querySelector(".remove-period");
            button.disabled = rows.length === 1;
            button.setAttribute("aria-label", `Remove period ${index + 1}`);
        });
    }

    function addPeriod() {
        const row = byId("period-template").content.firstElementChild.cloneNode(true);
        row.querySelector(".remove-period").addEventListener("click", () => {
            row.remove();
            updateRemoveButtons();
            addButton.focus();
        });
        container.append(row);
        updateRemoveButtons();
        return row;
    }

    addButton.addEventListener("click", () => addPeriod().querySelector("input").focus());
    return {
        reset() {
            container.replaceChildren();
            addPeriod();
        },
        values() {
            return fields().map(row => ({
                start: row.querySelector("[name=start]").value,
                end: row.querySelector("[name=end]").value,
                endDayOffset: row.querySelector("[name=nextDay]").checked ? 1 : 0
            }));
        },
        updateRemoveButtons
    };
}
