import { user } from "../stores/user.svelte.js";
import { resetPageState } from "./filterService.svelte.js";
import { initSSE, teardownEventSource } from "./sse-handler.js";
import { auth } from "../stores/auth.svelte.js";
import { clearValue, setValue } from "./store.js";
import { apiLogin, apiLogout, apiTriggerPasswordReset, apiTryAuthenticate } from "../api/apiAuth.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";
import { initSettingsSync } from "./appSettingsSyncService.svelte.js";
import { route } from "./utils.js";

const isFetching = {
    login: false,
    autoAuth: false,
    logout: false,
    triggerPasswordReset: false,
};

addEventListener("storage", (e) => {
    if (e.storageArea === localStorage && (e.key === "authToken" && e.key === null) && e.newValue === null) {
        logout();
    }
});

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
export async function logout() {
    if (isFetching.logout || !auth.token) return;

    isFetching.logout = true;

    try {
        const { resp } = await apiLogout();
        const normalized = normalizeResponse(resp);

        // If the response is unauthorized it should continue with the logout procedure
        if (!normalized.ok && normalized.errorType !== "UNAUTHORIZED") {
            if (handleGlobalApiError(normalized)) return;
        }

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

        await route("/");
    } finally {
        isFetching.logout = false;
    }
}

export async function login(email, password) {
    if (isFetching.login || !email || !password) return false;

    isFetching.login = true;

    try {
        const { resp, body } = await apiLogin(email, password);
        const normalized = normalizeResponse(resp);

        if (normalized.errorType === "RATE_LIMIT" && body?.details.lockedUntil) {
            const remainingMinutes = Math.ceil((new Date(body.details.lockedUntil).getTime() - Date.now()) / 60000);
            addToast({
                title: "Zu viele Anmeldeversuche",
                subTitle: `Konto gesperrt. Versuchen Sie es in ${remainingMinutes} Minute${remainingMinutes !== 1 ? "n" : ""} erneut.`,
                type: "error"
            });
            return false;
        }

        if (handleGlobalApiError(normalized)) return false;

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

        initSSE();
        initSettingsSync();

        return true;
    } finally {
        isFetching.login = false;
    }
}

export async function automaticallyAuthenticate() {
    // Note: Any failures during the request can be swallowed as this can only be triggered
    //       automatically when the app opens.

    // Technically it should be impossible to have two calls of this functions at the same time
    if (isFetching.autoAuth || !auth.token) return false;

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

export async function triggerPasswordReset(email) {
    if (isFetching.triggerPasswordReset || !email) return false;

    isFetching.triggerPasswordReset = true;

    try {
        const { resp } = await apiTriggerPasswordReset(email);
        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return false;

        addToast({
            title: "Reset Link versendet",
            subTitle: viewport.isMobile ? "" : "Der Link um das Passwort neu zu vergeben wurde an ihre E-Mail geschickt.",
            type: "success"
        });

        return true;
    } finally {
        isFetching.triggerPasswordReset = false;
    }
}
