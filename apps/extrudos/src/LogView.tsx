import { useEffect, useState } from 'react'
import { EmptyState } from '@jkos/ui'
import { useAuth } from '@jkos/auth-client'
import { why } from './bridge'
import { ask, pictureUrl, type LogEntry } from './http'

/** What was done to the printer, by whom, and what the watcher saw. */
export function LogView() {
  const [log, setLog] = useState<LogEntry[] | null>(null), [error, setError] = useState(''), { state } = useAuth()
  const me = state.status === 'authenticated' ? String(state.user.id) : ''
  useEffect(() => { ask('events').then(setLog, (e) => setError(why(e))) }, [])
  if (!log?.length) return <EmptyState line={error || (log ? 'Nothing has happened yet.' : 'Reading the record\u2026')} />
  return (
    <div className="page record"><ul className="rows">{log.map((l) => (
      <li key={l.id} className={l.kind}>
        <time className="hint">{new Date(l.at).toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })}</time>
        <span className="what">{l.text}{l.print && <span className="hint"> {l.print.replace(/\.gcode$/, '')}</span>}</span>
        {l.picture ? <a href={pictureUrl(`events/${l.id}/picture.jpg`)} target="_blank" rel="noreferrer">Picture</a> : null}
        <span className="hint">{l.who === 'watcher' ? 'Watcher' : l.who === me ? 'You' : `User ${l.who}`}</span>
      </li>))}</ul></div>
  )
}
