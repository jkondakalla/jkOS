// base.ts — where KourOS's backend is, and the header its JSON bodies carry. On its own so
// http.ts and signals.ts can each use it without importing one another.

/** The backend's origin: empty (same-origin) except in a dev build pointed elsewhere. */
export const API: string = (import.meta as any).env?.VITE_API_URL ?? '';

export const JSON_HEADERS = { 'Content-Type': 'application/json' };
