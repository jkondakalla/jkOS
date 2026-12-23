// The views' only way out: named requests, and events back. Two shells use these views, and each
// plugs in its own transport before they load: the desktop app (Electron, on the home network)
// and the server app (HTTP, behind jkAuth).
export interface Status { [object: string]: any }
export interface PrinterState { connected: boolean; klippy: string; message: string; status: Status }
export interface Line { at: number; text: string }
export interface Settings { host: string; mode: string; accent: string }
export interface Bridge {
  call(name: string, arg?: unknown): Promise<any>
  on(fn: (name: string, data: any) => void): void
  saveGcode?(): Promise<boolean>
}

export let bridge: Bridge
export const setBridge = (b: Bridge) => { bridge = b }
export const call = <T = any>(name: string, arg?: unknown): Promise<T> => bridge.call(name, arg)
/** Electron prefixes errors that cross the bridge. */
export const why = (e: unknown) => String((e as Error)?.message ?? e).replace(/^Error invoking remote method '[^']+': /, '').replace(/^\w*Error: /, '')
