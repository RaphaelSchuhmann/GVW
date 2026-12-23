import {
    apiAddMember, apiCheckMember,
    apiDeleteMember, apiExportMemberAsPDF, apiGetMemberDates,
    apiResetMembersPassword,
    apiUpdateMember,
    apiUpdateMemberStatus
} from "../api/apiMembers.svelte";
import { handleGenericErrors, handleGlobalApiError } from "../api/globalErrorHandler.svelte";
import { normalizeResponse } from "../api/http.svelte";
import { addToast } from "../stores/toasts.svelte";
import { viewport } from "../stores/viewport.svelte";
import { user } from "../stores/user.svelte.js";
import { membersStore } from "../stores/members.svelte.js";
import { extractFileNameFromContentDisposition } from "./fileService.svelte.js";
import { triggerFileDownload } from "./utils.js";

/**
 * Bidirectional mapping between internal voice identifiers and their
 * German display labels.
 *
 * @type {Object<string, string>}
 */
export const voiceMapI2D = {
    "tenor1": "1. Tenor",
    "tenor2": "2. Tenor",
    "bass1": "1. Bass",
    "bass2": "2. Bass",
    "other": "Sonstige"
};

/**
 * Bidirectional mapping between German voice display labels and their
 * internal identifiers (reverse of {@link voiceMapI2D}).
 *
 * @type {Object<string, string>}
 */
export const voiceMapD2I = {
    "1. Tenor": "tenor1",
    "2. Tenor": "tenor2",
    "1. Bass": "bass1",
    "2. Bass": "bass2",
    "Sonstige": "other"
}

/**
 * Bidirectional mapping between member status identifiers and their
 * German display labels.
 *
 * @type {Object<string, string>}
 */
export const statusMapI2D = {
    "active": "Aktiv",
    "inactive": "Passiv"
};

/**
 * Bidirectional mapping between German member status labels and their
 * internal identifiers (reverse of {@link statusMapI2D}).
 *
 * @type {Object<string, string>}
 */
export const statusMapD2I = {
    "Aktiv": "active",
    "Passiv": "inactive",
}

const isFetching = {
    checkMember: false,
    newMember: false,
    updateMember: false,
    updateStatus: false,
    deleteMember: false,
    resetPassword: false,
};

/**
 * IDs of members whose PDF export is currently in progress.
 * Used to suppress duplicate exports for the same member
 * while allowing exports for different members to proceed.
 *
 * @type {Set<string>}
 */
const pendingExports = new Set();

/**
 * AbortController for the currently running `getMemberDates` request.
 * Used to cancel stale requests when a new year is selected.
 *
 * @type {AbortController|null}
 */
let currentGetEntriesRequest = null;

/**
 * Map of in-flight member existence checks, keyed by member ID,
 * used to deduplicate concurrent requests for the same member.
 *
 * @type {Map<string, Promise<boolean>>}
 */
const pendingChecks = new Map();

/**
 * Checks whether a member with the given ID exists in the system.
 *
 * Responsibilities:
 * - Prevents duplicate API calls by reusing an in-flight request (`pendingChecks`)
 * - Validates input (returns false if no ID is provided)
 * - Performs API request to verify existence
 * - Delegates global API errors to the global handler
 *
 * Behavior:
 * - Returns `false` if:
 *   - No ID is provided
 *   - The API responds with HTTP 404 (member does not exist)
 * - Returns `true` if:
 *   - The member exists (any non-404 successful response)
 *   - A global API error occurs (e.g. UNAUTHORIZED, NETWORK)
 *   - An unexpected exception is thrown
 *
 * Notes:
 * - Concurrent calls share the same promise via `pendingChecks`
 *   to avoid redundant network requests.
 * - Errors default to `true` to avoid blocking dependent flows
 *   (e.g. route guards or navigation logic).
 *
 * @async
 * @function memberExists
 * @param {string} id - ID of the member to check
 * @returns {Promise<boolean>} Whether the member exists or should be treated as existing
 */
export async function memberExists(id) {
    if (!id) return false;

    if (pendingChecks.has(id)) return await pendingChecks.get(id);

    isFetching.checkMember = true;

    const request = (async () => {
        try {
            const { resp } = await apiCheckMember(id);
            const normalized = normalizeResponse(resp);

            if (normalized.status === 404) return false;

            if (handleGenericErrors(normalized)) return true;

            return true;
        } catch (e) {
            return true;
        } finally {
            pendingChecks.delete(id);
            if (pendingChecks.size === 0) {
                isFetching.checkMember = false;
            }
        }
    })();

    pendingChecks.set(id, request);
    return await request;
}

/**
 * Creates a new member in the system.
 *
 * Features:
 * - Prevents duplicate requests using `isFetching.newMember`
 * - Handles global API errors
 * - Handles domain-specific validation/conflict errors
 * - Displays success/error toasts
 *
 * @param {Object} member - Member data to create
 * @returns {Promise<void>}
 */
export async function newMember(member) {
    if (isFetching.newMember) return;
    isFetching.newMember = true;

    try {
        const { resp } = await apiAddMember(member);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        addToast({
            title: "Mitglied hinzugefügt",
            subTitle: viewport.isMobile ? "" : "Das neue Mitglied wurde erfolgreich im System hinzugefügt.",
            type: "success"
        });
    } finally {
        isFetching.newMember = false;
    }
}

/**
 * Deletes a member by ID.
 *
 * Features:
 * - Prevents duplicate requests using `isFetching.deleteMember`
 * - Handles global API errors
 * - Handles domain-specific deletion errors
 * - Displays success/error toasts
 *
 * @param {string} id - ID of the member to delete
 * @returns {Promise<void>}
 */
export async function removeMember(id) {
    if (isFetching.deleteMember) return;
    isFetching.deleteMember = true;

    try {
        const { resp } = await apiDeleteMember(id);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        addToast({
            title: "Mitglied gelöscht",
            subTitle: viewport.isMobile ? "" : "Das gewählte Mitglied wurde erfolgreich aus dem System gelöscht.",
            type: "success"
        });
    } finally {
        isFetching.deleteMember = false;
    }
}

/**
 * Toggles or updates the status of a member (e.g. active/inactive).
 *
 * Features:
 * - Prevents duplicate requests using `isFetching.updateStatus`
 * - Handles global API errors
 * - Handles domain-specific errors
 * - Displays success/error toasts
 *
 * @param {string} id - ID of the member whose status should be updated
 * @returns {Promise<void>}
 */
export async function switchMemberStatus(id) {
    if (isFetching.updateStatus) return;
    isFetching.updateStatus = true;

    try {
        const member = membersStore.raw.find(m => m.id === id);
        if (!member) {
            handleMemberError("NOTFOUND", "STATUS");
            return;
        }

        const { resp, body } = await apiUpdateMemberStatus(id, member.rev);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        const index = membersStore.raw.findIndex(m => m.id === id);
        if (index !== -1) {
            membersStore.raw[index] = {
                ...membersStore.raw[index],
                rev: body.rev_member
            };
        }

        addToast({
            title: "Mitgliedsstatus aktualisiert",
            subTitle: viewport.isMobile ? "" : "Der Status des Mitglieds wurde erfolgreich im System geändert.",
            type: "success"
        });
    } finally {
        isFetching.updateStatus = false;
    }
}

/**
 * Resets a member's password to a temporary value.
 *
 * Features:
 * - Prevents duplicate requests using `isFetching.resetPassword`
 * - Handles global API errors
 * - Handles domain-specific errors
 * - Displays success/error toasts
 *
 * @param {string} id - ID of the member
 * @returns {Promise<void>}
 */
export async function resetMemberPassword(id) {
    if (isFetching.resetPassword) return;
    isFetching.resetPassword = true;

    try {
        const { resp } = await apiResetMembersPassword(id);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        addToast({
            title: "Passwort zurückgesetzt",
            subTitle: viewport.isMobile ? "" : "Das Passwort wurde erfolgreich auf ein temporäres Passwort zurückgesetzt.",
            type: "success"
        });
    } finally {
        isFetching.resetPassword = false;
    }
}

/**
 * Updates an existing member's data.
 *
 * Features:
 * - Prevents duplicate requests using `isFetching.updateMember`
 * - Handles global API errors
 * - Handles domain-specific validation errors
 * - Displays success/error toasts
 *
 * @param {Object} member - Updated member data
 * @returns {Promise<void>}
 */
export async function updateMember(member) {
    if (isFetching.updateMember) return;
    isFetching.updateMember = true;

    try {
        const { resp, body } = await apiUpdateMember(member);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        Object.assign(user, { rev: body.rev_user });

        const index = membersStore.raw.findIndex(m => m.id === member.id);
        if (index !== -1) {
            membersStore.raw[index] = {
                ...membersStore.raw[index],
                ...member,
                rev: body.rev_member
            };
        }

        addToast({
            title: "Mitgliedsdaten aktualisiert",
            subTitle: viewport.isMobile ? "" : "Die Daten des Mitglieds wurden erfolgreich im System geändert.",
            type: "success"
        });
    } finally {
        isFetching.updateMember = false;
    }
}

/**
 * Fetches all member dates for a specific year.
 *
 * Responsibilities:
 * - Aborts any previously running request for a different year
 * - Returns `{ success: false, data: [] }` if the request is aborted or fails
 * - Delegates global API errors to the global handler
 * - Displays an error toast if the response data is incomplete
 *
 * @async
 * @param {string} year - The year to query
 * @returns {Promise<{success: boolean, data: Array}>} Whether the request succeeded and the list of member dates (empty array for years with no events)
 */
export async function getMemberDates(year) {
    currentGetEntriesRequest?.abort();

    const controller = new AbortController();
    currentGetEntriesRequest = controller;

    try {
        const { resp, body } = await apiGetMemberDates(year, controller.signal);
        if (controller.signal.aborted) return { success: false, data: [] };

        const normalized = normalizeResponse(resp);

        if (handleGlobalApiError(normalized)) return { success: false, data: [] };

        if (!Array.isArray(body.data)) {
            addToast({
                title: "Fehler beim laden der Termine",
                subTitle: viewport.isMobile ? "" : "Die Mitglieder Termine für das gewählte Jahr konnten nicht geladen werden.",
                type: "error"
            });
            return { success: false, data: [] };
        }

        return { success: true, data: body.data };
    } finally {
        if (currentGetEntriesRequest === controller) {
            currentGetEntriesRequest = null;
        }
    }
}

/**
 * Exports a member's data as a PDF file and triggers a browser download.
 *
 * Features:
 * - Prevents duplicate requests for the same member via `pendingExports`
 * - Handles global API errors
 * - Derives the filename from the `Content-Disposition` header,
 *   falling back to `{memberName}.pdf`
 * - Displays success/error toasts
 *
 * @param {string} memberName - Name of the member, used as fallback filename
 * @param {string} id - ID of the member to export
 * @returns {Promise<void>}
 */
export async function exportMemberAsPDF(memberName, id) {
    if (pendingExports.has(id)) return;

    pendingExports.add(id);

    try {
        const { resp, body } = await apiExportMemberAsPDF(id);
        const normalizedResponse = normalizeResponse(resp);

        if (handleGlobalApiError(normalizedResponse)) return;

        const contentDisposition = resp.headers.get("Content-Disposition");

        let filename = extractFileNameFromContentDisposition(contentDisposition);

        if (!filename.endsWith(".pdf")) {
            filename = `${memberName}.pdf`;
        }

        triggerFileDownload(body, filename);

        addToast({
            title: "Export erfolgreich",
            subTitle: viewport.isMobile ? "" : "Das exportierte Mitlgied wurde erfolgreich heruntergeladen.",
            type: "success"
        });
    } catch (e) {
        console.error("Error while downloading member pdf", e);
        addToast({
            title: "Download fehlgeschlagen",
            subTitle: viewport.isMobile ? "" : "Beim downloaded der PDF ist ein Fehler aufgetreten.",
            type: "error"
        });
    } finally {
        pendingExports.delete(id);
    }
}
