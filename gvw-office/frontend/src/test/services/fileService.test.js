import { describe, it, expect, vi } from 'vitest';

vi.mock('../../api/http.svelte.js', () => ({
    normalizeResponse: vi.fn((resp) => resp)
}));

vi.mock('../../api/apiFiles.svelte.js', () => ({
    apiLoadFile: vi.fn()
}));

vi.mock('../../api/globalErrorHandler.svelte.js', () => ({
    handleGlobalApiError: vi.fn(() => false)
}));

vi.mock('../../stores/toasts.svelte.js', () => ({
    addToast: vi.fn()
}));

import { extractFileNameFromContentDisposition } from '../../services/fileService.svelte.js';

describe('extractFileNameFromContentDisposition', () => {
    it('returns an empty string for missing headers', () => {
        expect(extractFileNameFromContentDisposition(null)).toBe('');
        expect(extractFileNameFromContentDisposition('')).toBe('');
    });

    it('extracts a plain quoted filename', () => {
        expect(extractFileNameFromContentDisposition('attachment; filename="report.pdf"')).toBe('report.pdf');
    });

    it('prefers and decodes the RFC 5987 filename* parameter', () => {
        const header = 'attachment; filename="=?UTF-8?Q?John_Doe.pdf?="; filename*=UTF-8\'\'John%20Doe.pdf';

        expect(extractFileNameFromContentDisposition(header)).toBe('John Doe.pdf');
    });

    it('decodes non-ASCII RFC 5987 filenames', () => {
        const header = 'attachment; filename="=?UTF-8?Q?M=C3=BCller,_J=C3=B6rg_=22Hans=22.pdf?="; filename*=UTF-8\'\'M%C3%BCller%2C%20J%C3%B6rg%20%22Hans%22.pdf';

        expect(extractFileNameFromContentDisposition(header)).toBe('Müller, Jörg "Hans".pdf');
    });

    it('decodes encoded-word filenames when filename* is absent', () => {
        expect(extractFileNameFromContentDisposition('attachment; filename="=?UTF-8?Q?John_Doe.pdf?="')).toBe('John Doe.pdf');
    });

    it('returns an empty string when no filename is present', () => {
        expect(extractFileNameFromContentDisposition('attachment')).toBe('');
    });
});
