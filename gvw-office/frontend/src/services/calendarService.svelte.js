import { apiGetCalendarEntriesForDay, apiGetDaysWithEventsForMonth } from "../api/apiCalendar.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";

let isFetching = {
    getDaysWithEvents: false,
};

let currentGetEntriesRequest = null;

export async function getDaysWithEventsForMonth(year, month) {
    // Note: if this gets a request queue make sure that the backend for this is optimized accordingly
    //       as the backend currently goes through all required databases on every request.
    if (isFetching.getDaysWithEvents || year == null || month == null || year < 0 || month < 0) return { success: false, data: [] };

    isFetching.getDaysWithEvents = true;

    try {
        const { resp, body } = await apiGetDaysWithEventsForMonth(year, month);
        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return { success: false, data: [] };

        if (!Array.isArray(body.dates)) {
            addToast({
                title: "Fehler beim laden des Kalendars",
                subTitle: viewport.isMobile ? "" : "Die Kalendar Daten sind unvollständig zurückgekommen.",
                type: "warning"
            });
            return { success: false, data: [] };
        }

        return { success: true, data: body.dates }
    } finally {
        isFetching.getDaysWithEvents = false;
    }
}

export async function getEntriesForDay(year, month, day) {
    currentGetEntriesRequest?.abort();

    const controller = new AbortController();
    currentGetEntriesRequest = controller;

    try {
        const { resp, body } = await apiGetCalendarEntriesForDay(year, month, day, controller.signal);
        if (controller.signal.aborted) return [];

        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return [];

        if (!Array.isArray(body.entries)) {
            addToast({
                title: "Fehler beim laden der Veranstaltungen",
                subTitle: viewport.isMobile ? "" : "Die Veranstaltungen für den gewählten Tag konnten nicht geladen werden.",
                type: "error"
            });
            return [];
        }

        return body.entries;
    } finally {
        if (currentGetEntriesRequest === controller) {
            currentGetEntriesRequest = null;
        }
    }
}
