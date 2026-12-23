// http.ts — the one fetch helper behind KourOS's typed API modules (api.ts, books/api.ts,
// player/api.ts). Each carried its own identical copy until 2026-09-25.
import { authFetch } from '@jkos/auth-client';
import { API, JSON_HEADERS } from './base';
import { signal } from './signals';

export { API, JSON_HEADERS };

/** Slower than this is worth knowing about. */
const SLOW_MS = 3000;
/** Answers, not faults: signed out, not allowed, not there, somebody else got there first. */
const EXPECTED = [401, 403, 404, 409];

/** authFetch `path` and parse its JSON (undefined for a 204). A non-2xx throws an Error whose
 *  `.status` rides along, message unchanged, so the offline write queue can tell a server
 *  VERDICT (4xx → drop the queued write) from a transport failure (fetch throws TypeError →
 *  keep it queued). See books/offline/writes.ts. */
export async function apiJson<T>(path: string, init?: RequestInit): Promise<T> {
  const t0 = Date.now();
  const r = await authFetch(`${API}${path}`, init);
  const surface = path.split('?')[0];
  if (!r.ok && !EXPECTED.includes(r.status)) signal({ kind: 'error', surface, value: r.status });
  else if (Date.now() - t0 > SLOW_MS && document.visibilityState === 'visible') signal({ kind: 'slow', surface, value: Date.now() - t0 });
  if (!r.ok) {
    const err = new Error(`${init?.method ?? 'GET'} ${path} failed: ${r.status}`) as Error & { status: number };
    err.status = r.status;
    throw err;
  }
  if (r.status === 204) return undefined as T;
  return r.json() as Promise<T>;
}
