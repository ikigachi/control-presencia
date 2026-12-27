export class AttendanceNotifications {
    #listeners = new Set();
    #announced = new Set();

    subscribe(listener) {
        this.#listeners.add(listener);
        return () => this.#listeners.delete(listener);
    }

    notify(decision) {
        if (decision.status !== "accepted" || this.#announced.has(decision.eventId))
            return;
        this.#announced.add(decision.eventId);
        for (const listener of this.#listeners)
            listener(decision);
    }
}
