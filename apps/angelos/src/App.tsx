import { useCallback, useEffect, useState, type ReactNode } from 'react'
import { injectJkOSTheme, STORAGE_KEYS } from '@jkos/design'
import { AUTH_URL, authContext, redirectToLogin, useAuth, useAuthProvider, useJkOSPreferences } from '@jkos/auth-client'
import { AppShell, AsyncView, Lab } from '@jkos/ui'
import { ago, ask, type Settings, type Story } from './api'
import { ReportView } from './ReportView'
import { NewsSettings } from './NewsSettings'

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
  const [settings, setSettings] = useState<Settings | null>(null)
  return (
    <AppShell guard={Guard} usePreferences={useJkOSPreferences} useUser={useShellUser} authUrl={AUTH_URL} brand={<>Angel<i>OS</i></>} className="an-shell"
      settingsExtra={settings && <NewsSettings value={settings} onChange={setSettings} />}>
      <Paper settings={settings} setSettings={setSettings} />
    </AppShell>
  )
}

const VIEWS = [['top', 'Today'], ['following', 'Following'], ['missed', 'Missed'], ['world', 'World'], ['us', 'US'], ['politics', 'Politics'], ['business', 'Business'], ['tech', 'Tech'], ['science', 'Science'], ['health', 'Health'], ['sports', 'Sports'], ['culture', 'Culture']] as const
const hashId = () => /^#\/story\/([\w-]+)$/.exec(location.hash)?.[1] ?? null

function Paper({ settings, setSettings }: { settings: Settings | null; setSettings: (s: Settings) => void }) {
  const [view, setView] = useState<string>('top'), [q, setQ] = useState(''), [open, setOpen] = useState(hashId)
  const { ai } = useJkOSPreferences()   // the suite's one AI switch
  const [list, setList] = useState<Story[] | null>(null), [error, setError] = useState<string | null>(null)
  useEffect(() => { ask<Settings>('settings').then(setSettings).catch(() => {}) }, [setSettings])
  useEffect(() => { const f = () => setOpen(hashId()); addEventListener('hashchange', f); return () => removeEventListener('hashchange', f) }, [])
  const load = useCallback(() => ask<Story[]>(`stories?limit=60&view=${view}&q=${encodeURIComponent(q)}`).then((l) => { setList(l); setError(null) }).catch((e: Error) => setError(e.message)), [view, q])
  useEffect(() => { setList(null); const t = setTimeout(load, q ? 250 : 0); return () => clearTimeout(t) }, [load, q, settings?.topics])
  // Today's reports are readied when the page is opened, and picked up as they come in
  useEffect(() => { if (settings) ask('reports', 'POST', { ai: ai.enabled }).catch(() => {}) }, [settings?.ai, ai.enabled]) // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    let n = 0
    const t = setInterval(() => { if (!document.hidden && (++n < 30 || n % 60 === 0)) load() }, 5000)
    return () => clearInterval(t)
  }, [load])
  const empty = q ? 'Nothing in the last three days mentions that' : view === 'following' ? (settings?.topics.length ? 'Nothing new on your topics' : 'Add topics to follow in Settings') : 'No stories here right now'
  return (
    <div className={'an' + (open ? ' reading' : '')}>
      <div className="jk-masthead an-top">
        <nav className="jk-scroll-none" aria-label="Sections">{VIEWS.map(([id, name]) => <button key={id} aria-current={view === id ? 'page' : undefined} className={'jk-masthead-tab' + (view === id ? ' jk-well' : '')} onClick={() => setView(id)}>{name}</button>)}</nav>
        <input className="jk-field" type="search" placeholder="Search the news" aria-label="Search the news" maxLength={100} value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      <main className="an-list jk-scroll">
        <AsyncView loading={!list && !error} loadingText="Reading the news" error={!list && !!error} errorText={error} empty={list?.length === 0} emptyText={empty}>
          <ol>{list?.map((s, i) => <Entry key={s.id} s={s} lead={i < 6 && view === 'top' && !q} on={open === s.id} />)}</ol>
        </AsyncView>
      </main>
      <section className="an-page jk-scroll" aria-label="Report">{open ? <ReportView key={open} id={open} ai={ai.enabled} /> : <p className="hint an-none">Pick a story to read its report</p>}</section>
    </div>
  )
}

function Entry({ s, lead, on }: { s: Story; lead: boolean; on: boolean }) {
  return (
    <li className={lead ? 'lead' : undefined}>
      <a href={`#/story/${s.id}`} aria-current={on ? 'true' : undefined}>
        <h2>{s.title}</h2>
        {lead && s.summary && <p>{s.summary}</p>}
        <span className="hint">{[s.sources === 1 ? s.source : `${s.source} and ${s.sources - 1} more`, ago(s.at), s.missed && `Little coverage on the ${s.missed}`].filter(Boolean).join(' · ')}</span>
      </a>
    </li>
  )
}
