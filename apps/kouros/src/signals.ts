// signals.ts — tells the server how listening went: what was skipped, finished, picked and
// searched for, and what failed. Best effort: a lost signal is never worth a broken page, so
// nothing here throws or retries. The server decides what is kept (backend/src/signals).
//
// ⚠️ Uses authFetch directly, never apiJson: apiJson reports ITS failures here.
import { useEffect, useState } from 'react';
import { authFetch } from '@jkos/auth-client';
import { API, JSON_HEADERS } from './base';

export type SignalKind = 'finish' | 'skip' | 'shown' | 'picked' | 'search' | 'stall' | 'slow' | 'error' | 'crash';
export interface Signal { kind: SignalKind; surface?: string; item_ref?: number; value?: number; text?: string }
export interface SignalSettings { recording: boolean; noticed_at: string | null; kept_months: number }

const SEND_AFTER_MS = 5000;
const BATCH = 50;   // the server's limit (backend/src/signals/vocabulary.js)
let queue: Signal[] = [];
let timer: ReturnType<typeof setTimeout> | null = null;
let off = false;

function flush(leaving = false) {
  if (timer) { clearTimeout(timer); timer = null; }
  while (queue.length && !off) {
    const events = queue.splice(0, BATCH);
    authFetch(`${API}/api/signals`, { method: 'POST', headers: JSON_HEADERS, body: JSON.stringify({ events }), keepalive: leaving })
      .then(async (r) => {
        // Off, or not allowed to write (a guest): stop sending until the page says otherwise.
        if (r.status === 401 || r.status === 403 || r.status === 404) off = true;
        else if (r.ok && (await r.json()).recording === false) off = true;
      })
      .catch(() => { /* offline: this batch is lost, on purpose */ });
  }
}

export function signal(s: Signal): void {
  if (off) return;
  queue.push(s.value == null ? s : { ...s, value: Math.max(0, Math.round(s.value)) });
  if (queue.length >= BATCH) flush();
  else timer ??= setTimeout(() => flush(), SEND_AFTER_MS);
}

/** The page someone is on, as a place: "album", never which album. */
const page = () => window.location.hash.replace(/^#\/?/, '').split(/[/?]/)[0] || 'home';

/** Unhandled failures, and the last batch when the page goes away. Called once (main.tsx). */
export function watchPage(): void {
  let crashes = 0;
  const crash = (e: unknown) => {
    if (++crashes > 5) return;   // a render loop is one problem, not five hundred
    signal({ kind: 'crash', surface: page(), text: e instanceof Error ? `${e.name}: ${e.message}` : String(e) });
  };
  window.addEventListener('error', (e) => { if (e.error) crash(e.error); });
  window.addEventListener('unhandledrejection', (e) => crash(e.reason));
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') flush(true); });
}

/* ── The switch ─────────────────────────────────────────────────────────────── */

let settings: SignalSettings | null = null;
const watchers = new Set<() => void>();
const publish = (s: SignalSettings) => {
  settings = s; off = !s.recording;
  if (off) queue = [];
  watchers.forEach((w) => w());
};

async function call(path: string, init?: RequestInit): Promise<Response> {
  const r = await authFetch(`${API}/api/signals${path}`, init);
  if (!r.ok) throw new Error(`signals ${init?.method ?? 'GET'} answered ${r.status}`);
  return r;
}

/** This person's setting, shared by the notice and the settings panel (null: not known). */
export function useSignalSettings(): SignalSettings | null {
  const [, redraw] = useState(0);
  useEffect(() => {
    const w = () => redraw((n) => n + 1);
    watchers.add(w);
    if (!settings) call('/settings').then((r) => r.json()).then(publish).catch(() => { /* no panel, no notice */ });
    return () => { watchers.delete(w); };
  }, []);
  return settings;
}

export async function setRecording(recording: boolean): Promise<void> {
  publish(await (await call('/settings', { method: 'PATCH', headers: JSON_HEADERS, body: JSON.stringify({ recording }) })).json());
}

export async function eraseSignals(): Promise<number> {
  queue = [];
  return (await (await call('', { method: 'DELETE' })).json()).deleted;
}

export async function downloadMyData(): Promise<void> {
  const url = URL.createObjectURL(await (await call('/export')).blob());
  const a = Object.assign(document.createElement('a'), { href: url, download: 'kouros-my-data.json' });
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
