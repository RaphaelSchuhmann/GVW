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
 * Prefers the RFC 5987 `filename*` parameter when present, falling back to the
 * quoted `filename` parameter. Encoded-word filenames are decoded as well.
 *
 * @param {string|null} contentDisposition - The Content-Disposition header value
 * @returns {string} The extracted filename, or an empty string if not present
 */
export function extractFileNameFromContentDisposition(contentDisposition) {
    if (!contentDisposition) return "";

    const extendedFilename = /filename\*\s*=\s*([^;]+)/i.exec(contentDisposition);
    if (extendedFilename) {
        const decoded = decodeRfc5987Value(extendedFilename[1].trim());
        if (decoded) return decoded;
    }

    const filename = /filename\s*=\s*"((?:\\.|[^"\\])*)"/i.exec(contentDisposition);
    if (!filename) return "";

    const encodedWord = decodeEncodedWord(filename[1]);
    if (encodedWord) return encodedWord;

    return filename[1].replace(/\\(.)/g, "$1");
}

/**
 * Decodes an RFC 5987 `filename*` parameter value.
 *
 * @param {string} value - The `filename*` parameter value
 * @returns {string|null} The decoded filename, or null if decoding fails
 */
function decodeRfc5987Value(value) {
    value = value.trim();
    if (value.startsWith('"') && value.endsWith('"')) {
        value = value.slice(1, -1);
    }

    const firstQuote = value.indexOf("'");
    if (firstQuote === -1) return null;

    const secondQuote = value.indexOf("'", firstQuote + 1);
    if (secondQuote === -1) return null;

    const charset = value.slice(0, firstQuote);
    const encoded = value.slice(secondQuote + 1);
    const bytes = percentDecodeToBytes(encoded);
    if (!bytes) return null;

    try {
        return new TextDecoder(charset).decode(bytes);
    } catch {
        return null;
    }
}

/**
 * Converts an RFC 5987 percent-encoded value to bytes.
 *
 * @param {string} value - The percent-encoded value
 * @returns {Uint8Array|null} The decoded bytes, or null if the encoding is invalid
 */
function percentDecodeToBytes(value) {
    const bytes = [];

    for (let i = 0; i < value.length; i++) {
        const char = value[i];

        if (char === "%") {
            if (i + 2 >= value.length) return null;

            const hex = value.slice(i + 1, i + 3);
            if (!/^[0-9A-Fa-f]{2}$/.test(hex)) return null;

            bytes.push(Number.parseInt(hex, 16));
            i += 2;
            continue;
        }

        bytes.push(char.codePointAt(0) & 0xff);
    }

    return new Uint8Array(bytes);
}

/**
 * Decodes an RFC 2047 encoded-word filename.
 *
 * @param {string} value - The encoded-word value
 * @returns {string|null} The decoded filename, or null if decoding fails
 */
function decodeEncodedWord(value) {
    const match = /^=\?([^?]+)\?([bBqQ])\?([^?]*)\?=$/.exec(value);
    if (!match) return null;

    const [, charset, encoding, encoded] = match;

    try {
        if (encoding.toUpperCase() === "B") {
            const binary = atob(encoded);
            const bytes = Uint8Array.from(binary, (char) => char.codePointAt(0));
            return new TextDecoder(charset).decode(bytes);
        }

        const bytes = [];
        for (let i = 0; i < encoded.length; i++) {
            const char = encoded[i];

            if (char === "=" && i + 2 < encoded.length) {
                const hex = encoded.slice(i + 1, i + 3);
                if (!/^[0-9A-Fa-f]{2}$/.test(hex)) return null;

                bytes.push(Number.parseInt(hex, 16));
                i += 2;
            } else if (char === "_") {
                bytes.push(32);
            } else {
                bytes.push(char.codePointAt(0) & 0xff);
            }
        }

        return new TextDecoder(charset).decode(new Uint8Array(bytes));
    } catch {
        return null;
    }
}
