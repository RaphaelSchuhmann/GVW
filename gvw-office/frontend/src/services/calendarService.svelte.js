import { apiGetDaysWithEventsForMonth } from "../api/apiCalendar.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";

let isFetching = {
    getDaysWithEvents: false
};

export async function getDaysWithEventsForMonth(year, month) {
    // Note: if this gets a request queue make sure that the backend for this is optimized accordingly
    //       as the backend currently goes through all required databases on every request.
    if (isFetching.getDaysWithEvents || !year || !month || year < 0 || month < 0) return { success: false, data: [] };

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
