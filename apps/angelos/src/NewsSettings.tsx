import { useState } from 'react'
import { Lab, TButton } from '@jkos/ui'
import { ask, type Settings } from './api'

/** AngelOS's own part of the settings drawer. */
export function NewsSettings({ value, onChange }: { value: Settings; onChange: (s: Settings) => void }) {
  const [draft, setDraft] = useState(''), [error, setError] = useState<string | null>(null)
  const save = (patch: Partial<Settings>) => ask<Settings>('settings', 'PATCH', patch).then((s) => { onChange(s); setError(null) }).catch((e: Error) => setError(e.message))
  const add = () => { if (draft.trim()) save({ topics: [...value.topics, draft] }).then(() => setDraft('')) }
  return (
    <section className="an-settings">
      <Lab size="sm">News</Lab>
      <label><input type="checkbox" className="jk-field-check" checked={value.ai} onChange={(e) => save({ ai: e.target.checked })} /> Have my AI write the reports</label>
      <p className="hint">{value.ai_ready ? 'Your PC writes the reports when its graphics card is free. Off, reports use the outlets’ own sentences.' : 'No AI is set up, so reports use the outlets’ own sentences.'}</p>
      <form onSubmit={(e) => { e.preventDefault(); add() }}><input className="jk-field" placeholder="Follow a topic" aria-label="Follow a topic" maxLength={60} value={draft} onChange={(e) => setDraft(e.target.value)} /><TButton type="submit">Follow</TButton></form>
      <ul>{value.topics.map((t) => <li key={t}><span>{t}</span><TButton quiet aria-label={`Stop following ${t}`} onClick={() => save({ topics: value.topics.filter((x) => x !== t) })}>Remove</TButton></li>)}</ul>
      {error && <p className="hint bad" role="alert">{error}</p>}
    </section>
  )
}
