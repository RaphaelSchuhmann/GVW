import { httpGet, parseBodySafe } from "./http.svelte";

const apiUrl = import.meta.env.VITE_API_URL;

/**
 * Fetches all days with events for a given month and year.
 *
 * Sends a GET request to `/calendar/{year}/{month}` endpoint with an Authorization header.
 *
 * @param {Number} year - the year to filter for.
 * @param {Number} month - the month to filter for.
 *
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp, body } = await apiGetDaysWithEventsForMonth();
 *
 * if (resp?.ok) {
 *   console.log("Dates: ", body.dates);
 * }
 */
export async function apiGetDaysWithEventsForMonth(year, month) {
    const resp = await httpGet(`${apiUrl}/calendar/${year}/${month}`);
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}

/**
 * Gets all calendar entries for a given day.
 *
 * Sends a GET request to `/calendar/{year}/{month}` endpoint with an Authorization header.
 *
 * @param {Number} year - the year to filter for.
 * @param {Number} month - the month to filter for.
 * @param {Number} day - the day to filter for.
 * @param {AbortSignal} [signal=null] - The abort signal from an AbortController.
 *
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp, body } = await apiGetCalendarEntriesForDay();
 *
 * if (resp?.ok) {
 *   console.log("Entries: ", body.entries);
 * }
 */
export async function apiGetCalendarEntriesForDay(year, month, day, signal) {
    const resp = await httpGet(`${apiUrl}/calendar/${year}/${month}/${day}`, "", true, signal);
    if (!resp) return { resp: null, body: null };
    try {
        const body = await parseBodySafe(resp);
        return { resp, body };
    } catch (err) {
        // Note: Any exception thrown here during a read should not be escalated further
        //       As it is essentially a failed request.
        return { resp: null, body: null };
    }
}
