// The page's only door: its own backend. No picture, font or script is loaded from an outlet.
import { authFetch } from '@jkos/auth-client'

const API: string = import.meta.env.VITE_API_URL ?? ''

export interface Story {
  id: string; title: string; summary: string; url: string; source: string; at: string; first_at: string; section: string | null
  sources: number; left: number; center: number; right: number; missed: 'left' | 'right' | null; report?: boolean
}
export interface Report extends Story {
  state: 'idle' | 'gathering' | 'waiting' | 'writing'; how: 'written' | 'quoted' | null; written_at: string | null
  points: { text: string; refs: number[] }[]; differ: string; unclear: string; quotes: { text: string; who: string; ref: number }[]
  cited: { n: number; source: string; title: string; url: string }[]
  coverage: { source: string; side: '' | 'left' | 'center' | 'right'; title: string; url: string; at: string }[]
}
export interface Settings { topics: string[]; ai: boolean; ai_ready: boolean }

export async function ask<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const r = await authFetch(`${API}/api/${path}`, body === undefined ? { method } : { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
  const json = await r.json().catch(() => null)
  if (!r.ok) throw new Error(json?.error ?? `The server answered ${r.status}`)
  return json as T
}

export function ago(iso: string, now = Date.now()) {
  const m = Math.max(0, Math.round((now - Date.parse(iso)) / 60_000))
  return m < 1 ? 'just now' : m < 60 ? `${m}m ago` : m < 1440 ? `${Math.floor(m / 60)}h ago` : `${Math.floor(m / 1440)}d ago`
}
