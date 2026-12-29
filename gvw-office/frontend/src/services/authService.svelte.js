import { user } from "../stores/user.svelte.js";
import { resetPageState } from "./filterService.svelte.js";
import { teardownEventSource } from "./sse-handler.js";
import { auth } from "../stores/auth.svelte.js";
import { clearValue, setValue } from "./store.js";
import { apiLogin, apiTryAuthenticate } from "../api/apiAuth.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";

const isFetching = {
    login: false,
    autoAuth: false,
}

/**
 * Logs out the current user by clearing all user-related data and authentication state.
 *
 * Responsibilities:
 * - Resets the user store to its initial empty state
 * - Resets the filter service page state
 * - Tears down active EventSource connections
 * - Clears the authentication token from the auth store
 * - Removes the persisted auth token from local storage
 *
 * Behavior:
 * - Fully de-authenticates the user
 * - Should be called on manual logout or session expiration
 *
 * @function logout
 * @returns {void}
 */
export function logout() {
    Object.assign(user, {
        name: "",
        email: "",
        role: "",
        loaded: false,
        phone: "",
        address: "",
        lastFetched: 0
    });

    resetPageState();
    teardownEventSource();

    Object.assign(auth, { token: "" });
    clearValue("authToken");
}

export async function login(email, password) {
    if (isFetching.login || !email || !password) return false;

    isFetching.login = true;

    try {
        const { resp, body } = await apiLogin(email, password);
        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return false;

        if (normalized.errorType === "RATE_LIMIT" && body?.lockedUntil) {
            const remainingMinutes = Math.ceil((new Date(body.lockedUntil).getTime() - Date.now()) / 60000);
            addToast({
                title: "Zu viele Anmeldeversuche",
                subTitle: `Konto gesperrt. Versuchen Sie es in ${remainingMinutes} Minute${remainingMinutes !== 1 ? "n" : ""} erneut.`,
                type: "error",
            });
            return false;
        }

        if (!body?.token) {
            console.log(body.token);
            addToast({
                title: "Anmeldung fehlgeschlagen",
                subTitle: viewport.isMobile ? "" : "Es ist ein Fehler aufgetreten. Bitte versuchen Sie es erneut.",
                type: "error"
            });
            return false;
        }

        setValue("authToken", body.token);

        Object.assign(auth, { token: body.token });
        Object.assign(user, { email: email });

        return true;
    } finally {
        isFetching.login = false;
    }
}

export async function automaticallyAuthenticate() {
    // Note: Any failures during the request can be swallowed as this can only be triggered
    //       automatically when the app opens.

    // Technically it should be impossible to have two calls of this functions at the same time
    if (isFetching.autoAuth) return false;

    isFetching.autoAuth = true;

    try {
        const { resp, body } = await apiTryAuthenticate();
        const normalized = normalizeResponse(resp);

        if (!body.email) return false;

        return !handleGlobalApiError(normalized);
    } finally {
        isFetching.autoAuth = false;
    }
}
