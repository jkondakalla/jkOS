import { useState, useEffect, useCallback } from 'react'
import './app.css'
import { injectJkOSTheme, STORAGE_KEYS } from '@jkos/design'
import { authFetch, AUTH_URL, useSessionKeepalive } from '@jkos/auth-client'
import { Sheet, Lab, Press, TButton } from '@jkos/ui'

// SylibOS on the web: pick a course, run a lesson. The watch runs the same engine
// offline (via Tonearm); this page is for kinds a keyboard suits (typing, numbers,
// formulas) and for any subject. Every call here is a route declared in
// backend/discovery.js.

if (!document.documentElement.hasAttribute('data-mode')) {
  const cached = (() => { try { return localStorage.getItem(STORAGE_KEYS.mode) } catch { return null } })()
  document.documentElement.setAttribute('data-mode', cached ?? 'paper')
}
injectJkOSTheme({})

const API = (import.meta as any).env?.VITE_API_URL ?? ''
const JKOS_AUTH_URL = (import.meta as any).env?.VITE_JKOS_AUTH_URL ?? AUTH_URL

/** The kinds this page can show. Drawing, speaking and pitch need the watch. */
const WEB_KINDS = ['mcq', 'typed', 'numeric', 'expr', 'cloze', 'order', 'match', 'flash']

type Progress = { new: number; learning: number; review: number; mastered: number; due: number }
type Course = { id: string; subject_title: string; title: string; description?: string; facets: number; enrolled: boolean; progress: Progress | null }
type Card = {
  facet: string; exercise: string; kind: string; reason: string; facetName: string
  item: { id: string; title: string; kind: string; payload: any }
  prompt: { text?: string; media?: string | string[] }
  choices?: any; answer?: any
}
type Verdict = { correct: boolean; grade: number; score: number | null }

const api = async (path: string, init?: RequestInit) => {
  const r = await authFetch(`${API}/api${path}`, init)
  const body = await r.json().catch(() => null)
  if (!r.ok) throw new Error(body?.error || `HTTP ${r.status}`)
  return body
}
const post = (path: string, body: unknown, method = 'POST') =>
  api(path, { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

export default function App() {
  const [user, setUser] = useState<any>(null)
  const [courses, setCourses] = useState<Course[]>([])
  const [course, setCourse] = useState<Course | null>(null)
  const [error, setError] = useState('')
  useSessionKeepalive()

  const loadCourses = useCallback(async () => {
    try { setCourses(await api('/courses')) } catch (e: any) { setError(e.message) }
  }, [])

  useEffect(() => {
    (async () => {
      try {
        const r = await authFetch(`${API}/api/auth/me`)
        if (r.ok) { setUser((await r.json()).user); loadCourses() } else setUser(false)
      } catch { setUser(false) }
    })()
  }, [loadCourses])
  useEffect(() => {
    if (user === false) window.location.href = `${JKOS_AUTH_URL}/auth/login?redirect_to=${encodeURIComponent(window.location.href)}`
  }, [user])

  if (!user) return null

  if (course) return <Lesson course={course} onDone={() => { setCourse(null); loadCourses() }} />

  const enroll = async (c: Course) => {
    try { await post('/enrollments', { course: c.id }); await loadCourses() } catch (e: any) { setError(e.message) }
  }

  return (
    <div className="app">
      <header className="app-header">
        <Press as="h1" className="app-title">SylibOS</Press>
        <Lab size="sm">{courses.length} course{courses.length === 1 ? '' : 's'}</Lab>
      </header>
      {error && <div className="error">{error}</div>}
      {courses.length === 0 && <div className="empty">No courses yet. An admin imports them as packs.</div>}
      {courses.map((c) => (
        <Sheet key={c.id} className="course">
          <div className="course-main">
            <Lab size="sm">{c.subject_title}</Lab>
            <div className="course-title">{c.title}</div>
            {c.description && <div className="course-desc">{c.description}</div>}
            {c.progress && (
              <div className="course-progress">
                {c.progress.mastered} mastered · {c.progress.review} in review · {c.progress.learning} learning · {c.progress.new} new
                {c.progress.due > 0 && <strong> · {c.progress.due} due</strong>}
              </div>
            )}
          </div>
          {c.enrolled
            ? <TButton onClick={() => setCourse(c)}>Practise</TButton>
            : <TButton quiet onClick={() => enroll(c)}>Start</TButton>}
        </Sheet>
      ))}
    </div>
  )
}

function Lesson({ course, onDone }: { course: Course; onDone: () => void }) {
  const [cards, setCards] = useState<Card[] | null>(null)
  const [i, setI] = useState(0)
  const [verdict, setVerdict] = useState<Verdict | null>(null)
  const [right, setRight] = useState(0)
  const [error, setError] = useState('')

  useEffect(() => {
    api(`/courses/${encodeURIComponent(course.id)}/lesson?kinds=${WEB_KINDS.join(',')}`)
      .then((l) => setCards(l.cards)).catch((e) => setError(e.message))
  }, [course.id])

  const submit = async (card: Card, answer: { response?: unknown; grade?: number }) => {
    try {
      const out = await post('/reviews', { reviews: [{
        id: crypto.randomUUID(), facet: card.facet, exercise: card.exercise, device: 'web', at: Date.now(), ...answer,
      }] })
      const r = out.results[0]
      setVerdict({ correct: r.correct, grade: r.grade, score: r.score })
      if (r.correct) setRight((n) => n + 1)
    } catch (e: any) { setError(e.message) }
  }

  if (error) return <div className="app"><div className="error">{error}</div><TButton onClick={onDone}>Back</TButton></div>
  if (!cards) return <div className="app"><div className="empty">Building your lesson…</div></div>
  if (i >= cards.length) {
    return (
      <div className="app">
        <Press as="h2">{cards.length ? `${right} of ${cards.length} right` : 'Nothing due right now'}</Press>
        <TButton onClick={onDone}>Back to courses</TButton>
      </div>
    )
  }
  const card = cards[i]
  return (
    <div className="app">
      <header className="app-header">
        <TButton quiet onClick={onDone}>Stop</TButton>
        <Lab size="sm">{i + 1} / {cards.length} · {card.reason}</Lab>
      </header>
      <Sheet className="card">
        <Lab size="sm">{card.item.title} · {card.facetName}</Lab>
        {card.prompt.text && <div className="prompt">{card.prompt.text}</div>}
        {[].concat((card.prompt.media as any) ?? []).map((sha: string) => <Media key={sha} sha={sha} />)}
        {!verdict && <Answer key={card.exercise} card={card} onAnswer={(a) => submit(card, a)} />}
        {verdict && (
          <div className={`verdict ${verdict.correct ? 'ok' : 'no'}`}>
            {verdict.correct ? (verdict.grade === 2 ? 'Right, but hard' : 'Right') : 'Not this time'}
            <TButton onClick={() => { setVerdict(null); setI(i + 1) }}>Next</TButton>
          </div>
        )}
      </Sheet>
    </div>
  )
}

function Media({ sha }: { sha: string }) {
  const [url, setUrl] = useState('')
  useEffect(() => {
    let u = ''
    authFetch(`${API}/api/media/${sha}`).then((r) => r.blob()).then((b) => { u = URL.createObjectURL(b); setUrl(u) }).catch(() => {})
    return () => { if (u) URL.revokeObjectURL(u) }
  }, [sha])
  if (!url) return null
  return <audio controls src={url} className="media" />
}

function Answer({ card, onAnswer }: { card: Card; onAnswer: (a: { response?: unknown; grade?: number }) => void }) {
  const [text, setText] = useState('')
  const [blanks, setBlanks] = useState<string[]>([])
  const [order, setOrder] = useState<{ i: number; text: string }[]>(card.kind === 'order' ? card.choices : [])
  const [pairs, setPairs] = useState<Record<number, number>>({})
  const [flipped, setFlipped] = useState(false)
  const send = (response: unknown) => onAnswer({ response })

  switch (card.kind) {
    case 'mcq':
      return <div className="choices">{(card.choices as string[]).map((c, k) =>
        <TButton key={k} onClick={() => send({ choice: k })}>{c}</TButton>)}</div>
    case 'typed': case 'expr': case 'numeric':
      return (
        <form className="add-row" onSubmit={(e) => { e.preventDefault(); send(card.kind === 'numeric' ? { value: text } : { text }) }}>
          <input autoFocus value={text} onChange={(e) => setText(e.target.value)}
            placeholder={card.kind === 'expr' ? `a formula in ${(card.choices?.vars || ['x']).join(', ')}, e.g. 3x^2` : card.kind === 'numeric' ? `a number${card.choices?.unit ? ` (${card.choices.unit})` : ''}` : 'your answer'} />
          <TButton>Check</TButton>
        </form>
      )
    case 'cloze': {
      const parts = String(card.choices.text).split('{{}}')
      return (
        <form onSubmit={(e) => { e.preventDefault(); send({ blanks }) }}>
          <div className="cloze">{parts.map((p, k) => (
            <span key={k}>{p}{k < parts.length - 1 && (
              <input value={blanks[k] ?? ''} onChange={(e) => { const b = [...blanks]; b[k] = e.target.value; setBlanks(b) }} />)}</span>
          ))}</div>
          <TButton>Check</TButton>
        </form>
      )
    }
    case 'order': {
      const move = (k: number, d: number) => { const o = [...order]; const j = k + d; if (j < 0 || j >= o.length) return; [o[k], o[j]] = [o[j], o[k]]; setOrder(o) }
      return (
        <div>
          {order.map((s, k) => (
            <div key={s.i} className="order-row">
              <span>{k + 1}. {s.text}</span>
              <span><TButton quiet onClick={() => move(k, -1)}>Up</TButton><TButton quiet onClick={() => move(k, 1)}>Down</TButton></span>
            </div>
          ))}
          <TButton onClick={() => send({ order: order.map((s) => s.i) })}>Check</TButton>
        </div>
      )
    }
    case 'match':
      return (
        <div>
          {(card.choices.left as string[]).map((l, k) => (
            <div key={k} className="order-row">
              <span>{l}</span>
              <select value={pairs[k] ?? ''} onChange={(e) => setPairs({ ...pairs, [k]: Number(e.target.value) })}>
                <option value="" disabled>choose</option>
                {(card.choices.right as { i: number; text: string }[]).map((r) => <option key={r.i} value={r.i}>{r.text}</option>)}
              </select>
            </div>
          ))}
          <TButton onClick={() => send({ pairs: Object.entries(pairs).map(([l, r]) => [Number(l), r]) })}>Check</TButton>
        </div>
      )
    case 'flash':
      return flipped
        ? (
          <div>
            <div className="prompt">{card.answer?.back}</div>
            <div className="choices">
              {[['Again', 1], ['Hard', 2], ['Good', 3], ['Easy', 4]].map(([label, g]) =>
                <TButton key={label} quiet={g !== 3} onClick={() => onAnswer({ grade: g as number })}>{label}</TButton>)}
            </div>
          </div>
        )
        : <TButton onClick={() => setFlipped(true)}>Show answer</TButton>
    default:
      return <div className="empty">This card needs the watch.</div>
  }
}
