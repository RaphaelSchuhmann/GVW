import { user } from "../stores/user.svelte.js";
import { resetPageState } from "./filterService.svelte.js";
import { teardownEventSource } from "./sse-handler.js";
import { auth } from "../stores/auth.svelte.js";
import { clearValue, setValue } from "./store.js";
import {
    apiChangePassword,
    apiLogin,
    apiLogout,
    apiTriggerPasswordReset,
    apiTryAuthenticate
} from "../api/apiAuth.svelte.js";
import { normalizeResponse } from "../api/http.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";
import { viewport } from "../stores/viewport.svelte.js";
import { route } from "./utils.js";

addEventListener("storage", (e) => {
    if (e.storageArea === localStorage && (e.key === "authToken" || e.key === null) && e.newValue === null) {
        logout();
    }
});

const isFetching = {
    login: false,
    autoAuth: false,
    logout: false,
    triggerPasswordReset: false,
    passwordChange: false,
};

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

        // If the response is unauthorized it should continue with the logout procedure.
        // Other failures are reported via toast but must not skip local cleanup.
        if (!normalized.ok && normalized.errorType !== "UNAUTHORIZED") {
            handleGlobalApiError(normalized);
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

/**
 * Logs in a user with email and password.
 *
 * Responsibilities:
 * - Calls the login API with the provided credentials
 * - Handles rate limiting by showing a toast with the remaining lock time
 * - Stores the returned auth token in the auth store and local storage
 * - Sets the user email in the user store
 *
 * Behavior:
 * - Returns `true` on successful login, `false` otherwise
 * - Shows error toasts for rate limiting or missing token in response
 * - Guards against concurrent login attempts
 *
 * @function login
 * @param {string} email - The user's email address
 * @param {string} password - The user's password
 * @returns {Promise<boolean>} `true` if login succeeded, `false` otherwise
 */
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

        return true;
    } finally {
        isFetching.login = false;
    }
}

/**
 * Attempts to automatically authenticate the user using the stored auth token.
 *
 * Responsibilities:
 * - Calls the authentication API to validate the current token
 * - Populates the user store with the returned user data
 *
 * Behavior:
 * - Returns `true` if authentication succeeded, `false` otherwise
 * - Failures are silently swallowed since this runs automatically on app start
 * - Guards against concurrent authentication attempts
 *
 * @function automaticallyAuthenticate
 * @returns {Promise<boolean>} `true` if authentication succeeded, `false` otherwise
 */
export async function automaticallyAuthenticate() {
    // Note: Any failures during the request can be swallowed as this can only be triggered
    //       automatically when the app opens.

    // Technically it should be impossible to have two calls of this functions at the same time
    if (isFetching.autoAuth || !auth.token) return false;

    isFetching.autoAuth = true;

    try {
        const { resp, body } = await apiTryAuthenticate();
        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return false;

        if (!body?.email) return false;

        return true;
    } finally {
        isFetching.autoAuth = false;
    }
}

/**
 * Triggers a password reset email for the given address.
 *
 * Responsibilities:
 * - Calls the password reset API with the provided email
 * - Shows a success toast when the reset link has been sent
 *
 * Behavior:
 * - Returns `true` if the reset request was accepted, `false` otherwise
 * - Shows error toasts via the global error handler on failure
 * - Guards against concurrent requests
 *
 * @function triggerPasswordReset
 * @param {string} email - The email address to send the reset link to
 * @returns {Promise<boolean>} `true` if the request succeeded, `false` otherwise
 */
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

/**
 * Sets a new password using a reset token.
 *
 * Responsibilities:
 * - Calls the change password API with the new password and reset token
 * - Shows a success toast when the password has been set
 *
 * Behavior:
 * - Returns `true` if the password was changed successfully, `false` otherwise
 * - Shows an error toast if the reset token has expired
 * - Shows error toasts via the global error handler on other failures
 * - Guards against concurrent requests
 *
 * @function changePassword
 * @param {string} password - The new password
 * @param {string} resetToken - The token received via the password reset email
 * @returns {Promise<boolean>} `true` if the password was changed, `false` otherwise
 */
export async function changePassword(password, resetToken) {
    if (isFetching.passwordChange || !password || !resetToken) return false;

    isFetching.passwordChange = true;

    try {
        const { resp } = await apiChangePassword(password, resetToken);
        const normalized = normalizeResponse(resp);

        if (normalized.errorType === "EXPIRED") {
            addToast({
                title: "Link abgelaufen",
                subTitle: viewport.isMobile ? "" : "Der Link zum Zurücksetzen Ihres Passworts ist nicht mehr gültig. Bitte fordern Sie einen neuen Link an.",
                type: "error"
            });
            return false;
        }

        if (handleGlobalApiError(normalized)) return false;

        addToast({
            title: "Passwort erfolgreich gesetzt",
            subTitle: viewport.isMobile ? "" : "Ihr Passwort wurde erfolgreich gesetzt. Bitte melden Sie sich erneut an.",
            type: "success"
        });

        return true;
    } finally {
        isFetching.passwordChange = false;
    }
}
