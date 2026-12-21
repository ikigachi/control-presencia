import { post, request, RequestError } from "./web.js";

const storageKey = "attendance-punch";
const wait = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds));

export class PunchSubmission {
    #current = this.#restore();

    get current() {
        return this.#current;
    }

    async send(punch) {
        this.#remember({ ...punch, queued: false });
        const { eventId, employee, type } = punch;
        let receipt;
        try {
            receipt = await post("/api/punches", { eventId, employee, type });
        } catch (failure) {
            if (failure instanceof RequestError && [400, 404, 409].includes(failure.status))
                this.#remember(null);
            throw failure;
        }
        if (receipt.eventId !== eventId || receipt.status !== "queued")
            throw new Error("Tracking returned an unexpected confirmation.");
        this.#remember({ ...punch, queued: true });
    }

    async result(timeout = 5000) {
        const punch = this.#current;
        try {
            const result = await request(`/api/punches/${encodeURIComponent(punch.eventId)}`, {
                signal: AbortSignal.timeout(timeout)
            });
            if (result.eventId !== punch.eventId || result.employee !== punch.employee || result.type !== punch.type
                    || !["accepted", "rejected"].includes(result.status))
                throw new Error("Attendance returned an unexpected decision.");
            this.#remember(null);
            return result;
        } catch (failure) {
            if (failure instanceof RequestError && failure.status === 404 && failure.code === "punch_not_found")
                return null;
            throw failure;
        }
    }

    async waitForResult() {
        const deadline = performance.now() + 10_000;
        let remaining = 10_000;
        while (remaining > 0) {
            try {
                const result = await this.result(Math.max(1, Math.ceil(remaining)));
                if (result)
                    return result;
            } catch (failure) {
                if (failure.name === "TimeoutError" && deadline - performance.now() < 20)
                    return null;
                throw failure;
            }
            await wait(Math.max(0, Math.min(700, deadline - performance.now())));
            remaining = deadline - performance.now();
        }
        return null;
    }

    #restore() {
        try {
            const value = JSON.parse(sessionStorage.getItem(storageKey));
            if (typeof value?.eventId === "string" && typeof value.employee === "string"
                    && ["in", "out"].includes(value.type))
                return value;
        } catch {
            return null;
        }
        return null;
    }

    #remember(punch) {
        this.#current = punch;
        try {
            if (punch)
                sessionStorage.setItem(storageKey, JSON.stringify(punch));
            else
                sessionStorage.removeItem(storageKey);
        } catch {
            return;
        }
    }
}
