import { useEffect, useState, type ReactNode } from 'react'
import { injectJkOSTheme, STORAGE_KEYS } from '@jkos/design'
import { AUTH_URL, authContext, redirectToLogin, useAuth, useAuthProvider, useJkOSPreferences } from '@jkos/auth-client'
import { AppShell, Lab, TButton } from '@jkos/ui'
import { bridge } from './bridge'
import { startPolling, type WatchState } from './http'
import { isPrinting, notice, printer } from './store'
import { PrinterView } from './PrinterView'
import { FilesView } from './FilesView'
import { Picture, Watcher } from './Watcher'
import { LogView } from './LogView'

// The last known face, before the first paint
if (!document.documentElement.hasAttribute('data-mode')) {
  const cached = (() => { try { return localStorage.getItem(STORAGE_KEYS.mode) } catch { return null } })()
  document.documentElement.setAttribute('data-mode', cached ?? 'paper')
}
injectJkOSTheme({})

function Guard({ children }: { children: ReactNode }) {
  const auth = useAuthProvider(), { status } = auth.state
  useEffect(() => { if (status === 'unauthenticated') redirectToLogin() }, [status])
  return <authContext.Provider value={auth}>{status === 'authenticated' ? children : <Lab size="sm" className="veil-note">{status === 'loading' ? 'Checking your session' : 'Going to sign-in'}</Lab>}</authContext.Provider>
}
function useShellUser() {
  const { state } = useAuth()
  return state.status === 'authenticated' ? state.user : null
}

export default function App() {
  return <AppShell guard={Guard} usePreferences={useJkOSPreferences} useUser={useShellUser} authUrl={AUTH_URL} brand={<>Extrud<i>OS</i></>} className="ex-shell"><Content /></AppShell>
}

const TABS = ['Printer', 'Files', 'Record'] as const
function Content() {
  const [tab, setTab] = useState<(typeof TABS)[number]>('Printer'), [watch, setWatch] = useState<WatchState | null>(null)
  const s = printer.use(), note = notice.use(), job = s.status.print_stats?.state
  useEffect(() => { bridge.on((name, data) => { if (name === 'watch') setWatch(data) }); startPolling() }, [])
  useEffect(() => { document.title = watch?.alarm ? 'Check the print! ExtrudOS' : isPrinting(s) ? `${Math.round((s.status.virtual_sdcard?.progress ?? 0) * 100)}% ExtrudOS` : 'ExtrudOS' })
  const [led, label] = !s.connected ? ['danger steady', 'Offline'] : s.klippy !== 'ready' ? ['danger', 'Needs attention'] : watch?.alarm ? ['danger', 'Check the print'] : job === 'printing' ? ['accent', 'Printing'] : job === 'paused' ? ['secondary', 'Paused'] : job === 'error' ? ['danger', 'Print failed'] : ['ok steady', 'Ready']
  return (
    <div className="app">
      <div className="jk-masthead top">
        <nav role="tablist" aria-label="Views">{TABS.map((t) => <button key={t} role="tab" aria-selected={tab === t} className={'jk-masthead-tab' + (tab === t ? ' jk-well' : '')} onClick={() => setTab(t)}>{t}</button>)}</nav>
        <span className="lamp"><span className={'jk-led ' + led} aria-hidden="true" />{label}</span>
      </div>
      <main>
        {tab === 'Printer' && <PrinterView camera={<Picture on={s.connected} box={watch?.alarm?.box} />} watch={watch && <Watcher watch={watch} />} />}
        {tab === 'Files' && <FilesView onPrinting={() => setTab('Printer')} />}
        {tab === 'Record' && <LogView />}
      </main>
      {note && <div className={'notice jk-sheet' + (note.bad ? ' bad' : '')} role={note.bad ? 'alert' : 'status'}><span>{note.text}</span><TButton quiet onClick={() => notice.set(null)}>Close</TButton></div>}
    </div>
  )
}
