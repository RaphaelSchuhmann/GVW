import { normalizeResponse } from "../api/http.svelte.js";
import { apiLoadFile } from "../api/apiFiles.svelte.js";
import { handleGlobalApiError } from "../api/globalErrorHandler.svelte.js";
import { addToast } from "../stores/toasts.svelte.js";

/**
 * Set of file extensions supported for upload/processing in the library.
 *
 * @type {Set<string>}
 */
export const supportedFileTypes = new Set(["pdf", "png", "jpg", "jpeg", "gif", "mp3", "wav", "midi", "mid", "xml", "musicxml", "mxl", "mscz", "mscx", "sib", "musx", "cap", "capx", "gp", "gp5", "gp3", "gp4", "gpx"]);

/**
 * Set of file extensions that can be previewed inline.
 *
 * @type {Set<string>}
 */
export const supportedPreviewTypes = new Set(["pdf", "png", "jpg", "jpeg", "gif", "mp3", "wav", "gp", "gp5", "gp3", "gp4", "gpx"]);

/**
 * Maps file extensions to their preview renderer type.
 *
 * Values: "PDF", "img", "audio", or "at" (alphaTab).
 *
 * @type {Object<string, string>}
 */
export const previewTypesMap = {
    "pdf": "PDF",
    "png": "img",
    "jpg": "img",
    "jpeg": "img",
    "gif": "img",
    "mp3": "audio",
    "wav": "audio",
    "gp": "at", // at -> alphaTab
    "gp5": "at",
    "gp3": "at",
    "gp4": "at",
    "gpx": "at"
};

/**
 * Loads a file from the backend and determines whether it can be previewed.
 *
 * Responsibilities:
 * - Fetches the file via the API
 * - Delegates global API errors to the global handler
 * - Displays an error toast if the received data is empty
 * - Extracts the filename and extension from the Content-Disposition header
 *
 * @async
 * @param {string} service - The service context used to resolve the file (e.g. "library", "report")
 * @param {string} documentId - ID of the document the file belongs to
 * @param {string} fileId - ID of the file to load
 * @returns {Promise<{isPreviewable: boolean, extension: string, filename: string, blob: Blob}|undefined>}
 *          Preview information, or undefined if the request failed
 */
export async function filePreviewable(service, documentId, fileId) {
    const { resp, body } = await apiLoadFile(service, documentId, fileId);
    const normalized = normalizeResponse(resp);

    if (handleGlobalApiError(normalized)) return;

    const blob = new Blob([body]);

    if (blob.size <= 0) {
        addToast({
            title: "Unerwarteter Fehler",
            subTitle: !isMobile ? "Die empfangenen Daten sind unvollständig. Bitte versuchen Sie es erneut." : "",
            type: "error"
        });
        return;
    }

    const contentDisposition = resp.headers.get("Content-Disposition");

    const filename = extractFileNameFromContentDisposition(contentDisposition);
    const dotIndex = filename.lastIndexOf(".");
    const extension = dotIndex === -1 ? "" : filename.substring(dotIndex + 1);

    return {
        isPreviewable: Boolean(extension) && supportedPreviewTypes.has(extension),
        extension: extension,
        filename: filename,
        blob: blob
    };
}

/**
 * Extracts the filename from a Content-Disposition header value.
 *
 * @param {string|null} contentDisposition - The Content-Disposition header value
 * @returns {string} The extracted filename, or an empty string if not present
 */
export function extractFileNameFromContentDisposition(contentDisposition) {
    if (!contentDisposition) return "";

    const match = contentDisposition.match(/filename="(.*?)"/);
    return match && match.length > 0 ? match[1] : "";
}