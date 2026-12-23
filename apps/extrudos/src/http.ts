// The server app's transport: plain requests to ExtrudOS's own backend, and a poll of its state.
// Polling on purpose: every answer re-checks the session, so a signed-out tab stops at once.
import { authFetch } from '@jkos/auth-client'
import { setBridge, type PrinterState } from './bridge'

const API: string = import.meta.env.VITE_API_URL ?? ''
export const pictureUrl = (path: string) => `${API}/api/${path}`
export interface WatchState { status: 'idle' | 'starting' | 'watching' | 'blind' | 'off'; mode: 'pause' | 'warn' | 'off'; reason: string | null; score: number; lookedAt: number | null; alarm: { at: number; score: number; paused: boolean; box: number[] | null } | null }
export interface LogEntry { id: number; at: number; who: string; kind: 'alarm' | 'sight' | 'action' | 'refused'; text: string; print: string | null; score: number | null; picture: 0 | 1 }

export async function ask(path: string, init?: RequestInit) {
  const r = await authFetch(`${API}/api/${path}`, init)
  const body = await r.json().catch(() => null)
  if (!r.ok) throw Object.assign(new Error(body?.error ?? `The server answered ${r.status}`), { status: r.status })
  return body
}

const READS = ['files', 'history', 'inspect']
const listeners: ((name: string, data: unknown) => void)[] = []
const tell = (name: string, data: unknown) => listeners.forEach((f) => f(name, data))
const OFFLINE: PrinterState = { connected: false, klippy: 'offline', message: '', status: {} }

let timer = 0
async function poll() {
  clearTimeout(timer)
  if (!document.hidden) {
    try { const s = await ask('state'); tell('state', s.printer); tell('watch', s.watch) } catch (e) {
      const err = e as Error & { status?: number }
      tell('state', { ...OFFLINE, message: err.status === 403 ? err.message : 'Can\u2019t reach the server' })
      tell('watch', null)
      if (err.status === 403) return
    }
  }
  timer = window.setTimeout(poll, 1000)
}
document.addEventListener('visibilitychange', () => { if (!document.hidden) poll() })
/** Called once somebody is signed in. */
export const startPolling = poll

setBridge({
  on: (f) => { listeners.push(f) },
  call: async (name, arg) => {
    const what = name.replace(/^printer\./, '')
    if (what === 'state') return { ...OFFLINE, message: 'Connecting\u2026' }
    if (what === 'lines') return []
    if (READS.includes(what)) return ask(`read/${what}${arg === undefined ? '' : `?arg=${encodeURIComponent(String(arg))}`}`)
    const r = await ask(`do/${what}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(arg === undefined ? {} : { arg }) })
    if (r?.watch) tell('watch', r.watch)
    return r
  },
})
