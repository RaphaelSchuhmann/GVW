import { apiGetCalendarEntriesForDay, apiGetDaysWithEventsForMonth } from "../api/apiCalendar.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";

let isFetching = {
    getDaysWithEvents: false,
};

/**
 * AbortController for the currently running `getEntriesForDay` request.
 * Used to cancel stale requests when a new day is selected.
 *
 * @type {AbortController|null}
 */
let currentGetEntriesRequest = null;

/**
 * Fetches all days within a month that contain calendar events.
 *
 * Responsibilities:
 * - Prevents duplicate requests using `isFetching.getDaysWithEvents`
 * - Validates year/month input
 * - Delegates global API errors to the global handler
 * - Displays a warning toast if the response data is incomplete
 *
 * @async
 * @param {number} year - The year of the month to query
 * @param {number} month - The month to query (0-indexed)
 * @returns {Promise<{success: boolean, data: Array}>} Whether the request succeeded and the list of dates with events
 */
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

/**
 * Fetches all calendar entries for a specific day.
 *
 * Responsibilities:
 * - Aborts any previously running request for a different day
 * - Returns an empty array if the request is aborted or fails
 * - Delegates global API errors to the global handler
 * - Displays an error toast if the response data is incomplete
 *
 * @async
 * @param {number} year - The year of the day to query
 * @param {number} month - The month of the day to query (0-indexed)
 * @param {number} day - The day of the month to query
 * @returns {Promise<Array>} List of calendar entries for the given day, or an empty array on failure
 */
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
