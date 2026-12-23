import { useEffect, useState } from 'react'
import { AsyncView, Lab } from '@jkos/ui'
import { ago, ask, type Report } from './api'

const DOING = { gathering: 'Reading the coverage', waiting: 'Waiting for the AI computer', writing: 'Writing your report' }

export function ReportView({ id, ai }: { id: string; ai: boolean }) {
  const [r, setR] = useState<Report | null>(null), [error, setError] = useState<string | null>(null)
  useEffect(() => {
    let timer = 0, live = true
    const read = async () => {
      try {
        const next = await ask<Report>(`report/${id}`)
        if (!live) return
        setR(next); setError(null)
        if (next.state !== 'idle') timer = window.setTimeout(read, 1500)
      } catch (e) { if (live) setError((e as Error).message) }
    }
    ask('reports', 'POST', { story: id, ai }).catch(() => {}).finally(read)
    return () => { live = false; clearTimeout(timer) }
  }, [id, ai])
  return <AsyncView loading={!r && !error} loadingText="Opening the report" error={!r && !!error} errorText={error}>{r && <Body r={r} />}</AsyncView>
}

function Body({ r }: { r: Report }) {
  const cite = (n: number) => { const c = r.cited.find((x) => x.n === n); return c && <a key={n} className="ref" href={c.url} target="_blank" rel="noopener noreferrer" title={c.title}>{c.source}</a> }
  const named = (refs: number[]) => <span className="refs">{refs.slice(0, 3).map(cite)}{refs.length > 3 && <span className="hint">+{refs.length - 3}</span>}</span>
  return (
    <article>
      <a className="back" href="#/">Back to the news</a>
      <h1>{r.title}</h1>
      <p className="hint">{r.sources} {r.sources === 1 ? 'outlet' : 'outlets'} · {ago(r.at)}{r.state !== 'idle' && <span className="doing"><span className="jk-led accent" aria-hidden="true" />{DOING[r.state]}</span>}</p>
      <p className="summary">{r.summary}</p>
      {r.points.length > 0 && <ul className="points">{r.points.map((p) => <li key={p.text}>{p.text} {named(p.refs)}</li>)}</ul>}
      {r.quotes.map((q) => <blockquote key={q.text}>“{q.text}”<footer>{q.who}, in {cite(q.ref)}</footer></blockquote>)}
      {r.differ && <><h3>Where accounts differ</h3><p>{r.differ}</p></>}
      {r.unclear && <><h3>Not known yet</h3><p>{r.unclear}</p></>}
      {r.how && <p className="hint how">{r.how === 'written' ? `Written by your AI ${ago(r.written_at!)} from the sources named here. It can be wrong: open one to check.` : 'In the outlets’ own words. No AI has summed this up.'}</p>}
      <Spread r={r} />
      <details>
        <summary>All coverage</summary>
        <ul className="coverage">{r.coverage.map((c) => <li key={c.source}><a href={c.url} target="_blank" rel="noopener noreferrer"><Lab size="sm" as="span">{c.source}</Lab><span>{c.title}</span></a></li>)}</ul>
      </details>
    </article>
  )
}

function Spread({ r }: { r: Report }) {
  const sides = [['left', r.left], ['center', r.center], ['right', r.right]] as const
  const total = r.left + r.center + r.right
  if (total < 3) return null
  return (
    <div className="spread" role="img" aria-label={`Estimated leaning of the outlets: ${r.left} left, ${r.center} center, ${r.right} right`}>
      <svg className="bar" viewBox={`0 0 ${total} 1`} preserveAspectRatio="none" aria-hidden="true">{sides.map(([k, n], i) => <rect key={k} data-side={k} x={sides.slice(0, i).reduce((t, x) => t + x[1], 0)} width={n} height="1" />)}</svg>
      <div className="hint names"><span>Left {r.left}</span><span>Center {r.center}</span><span>Right {r.right}</span></div>
    </div>
  )
}
