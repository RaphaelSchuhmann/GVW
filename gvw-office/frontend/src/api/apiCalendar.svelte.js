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
 * The response body may include complete bug report objects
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
