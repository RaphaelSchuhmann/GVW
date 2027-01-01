import { httpGet, httpPost, parseBodySafe } from "./http.svelte";

// @ts-ignore
const apiUrl = import.meta.env.VITE_API_URL;

/**
 * Authenticates a user using email and password credentials.
 *
 * Sends a POST request to the `/auth/login` endpoint without an
 * Authorization header.
 *
 * @param {string} email - The user's email address.
 * @param {string} password - The user's password.
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * The response body may include authentication-related data such as
 * an auth token and password-change flags.
 *
 * @example
 * const { resp, body } = await apiLogin("user@example.com", "password123");
 * if (resp?.ok) {
 *   console.log(body.authToken);
 * }
 */
export async function apiLogin(email, password) {
    const resp = await httpPost(`${apiUrl}/auth/login`, { email: email, password: password }, false);
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}

/**
 * Attempts to authenticate a user using an existing authentication token.
 *
 * Sends a GET request to the `/auth/auto` endpoint with the token
 * provided as an Authorization header.
 *
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp } = await apiTryAuthenticate();
 * if (resp?.ok) {
 *   console.log("Authenticated");
 * }
 */
export async function apiTryAuthenticate() {
    const resp = await httpGet(`${apiUrl}/auth/auto`);
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}

/**
 * Logs out the user.
 *
 * Sends a GET request to the `/auth/logout` endpoint with the token
 * provided as an Authorization header.
 *
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp } = await apiLogout();
 * if (resp?.ok) {
 *   console.log("Logged out");
 * }
 */
export async function apiLogout() {
    const resp = await httpGet(`${apiUrl}/auth/logout`);
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}

/**
 * Triggers a password reset email for the given address.
 *
 * Sends a POST request to the `/auth/trigger/reset` endpoint without an
 * Authorization header.
 *
 * @param {string} email - The email address to send the reset link to.
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp } = await apiTriggerPasswordReset("user@example.com");
 * if (resp?.ok) {
 *   console.log("Reset link sent");
 * }
 */
export async function apiTriggerPasswordReset(email) {
    const resp = await httpPost(`${apiUrl}/auth/trigger/reset`, { email: email }, false);
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}

/**
 * Sets a new password using a reset token.
 *
 * Sends a POST request to the `/auth/change-password` endpoint with the
 * reset token and new password in the request body.
 *
 * @param {string} password - The new password.
 * @param {string} token - The reset token received via the password reset email.
 * @returns {Promise<{ resp: Response | null, body: any | null }>}
 * An object containing the raw fetch Response (`resp`) and the parsed
 * JSON response body (`body`). Returns `{ resp: null, body: null }`
 * if the request fails before a response is received.
 *
 * @example
 * const { resp } = await apiChangePassword("newPassword123", "reset-token");
 * if (resp?.ok) {
 *   console.log("Password changed");
 * }
 */
export async function apiChangePassword(password, token) {
    const resp = await httpPost(`${apiUrl}/auth/change-password`, { resetToken: token, password: password });
    if (!resp) return { resp: null, body: null };
    const body = await parseBodySafe(resp);
    return { resp, body };
}