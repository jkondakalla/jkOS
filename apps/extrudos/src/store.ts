import { useSyncExternalStore, type CSSProperties } from 'react'
import { bridge, call, type Line, type PrinterState } from './bridge'

/** The one inline style the suite allows: custom properties carrying what data decides. */
export const vars = (v: Record<`--${string}`, string | number>) => v as CSSProperties

function store<T>(value: T) {
  const subs = new Set<() => void>()
  return {
    get: () => value,
    set: (v: T) => { value = v; subs.forEach((f) => f()) },
    use: () => useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f) }, () => value),
  }
}
export const printer = store<PrinterState>({ connected: false, klippy: 'offline', message: 'Connecting\u2026', status: {} })
export const lines = store<Line[]>([])
export const progress = store(0)
export const filesChanged = store(0)
export const notice = store<{ text: string; bad: boolean } | null>(null)

bridge.on((name, data) => {
  if (name === 'state') printer.set(data)
  else if (name === 'line') lines.set([...lines.get(), data].slice(-500))
  else if (name === 'progress') progress.set(data)
  else if (name === 'files') filesChanged.set(filesChanged.get() + 1)
})
call('printer.state').then(printer.set, () => {})
call('printer.lines').then(lines.set, () => {})

let timer = 0
export function say(text: string, bad = false) {
  clearTimeout(timer)
  notice.set({ text, bad })
  timer = window.setTimeout(() => notice.set(null), bad ? 12000 : 5000)
}

export const isPrinting = (s: PrinterState) => ['printing', 'paused'].includes(s.status.print_stats?.state)
export const isReady = (s: PrinterState) => s.connected && s.klippy === 'ready'

export function clock(seconds: number) {
  const m = Math.max(0, Math.round(seconds / 60))
  return m >= 60 ? `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, '0')} min` : `${m} min`
}

export interface Bay { letter: string; index: number; material: string | null; color: string | null; loaded: boolean }
export function bays(s: PrinterState): Bay[] {
  const box = s.status.box, unit = box?.T1
  if (!unit || unit.state !== 'connect') return []
  return ['A', 'B', 'C', 'D'].map((letter, index) => {
    const id = 'T1' + letter
    const spool = (box.same_material ?? []).find((m: any[]) => m[2]?.includes(id))
    const c = String(unit.color_value?.[index] ?? '')
    return { letter, index, material: spool?.[3] ?? null, color: /^0[0-9a-f]{6}$/i.test(c) ? '#' + c.slice(1) : null, loaded: unit.filament === id || unit.filament === letter }
  })
}
