/**
 * hud/Assistant.tsx — the assistant's card: a conversation, and a question before each change.
 *
 * @jkos/harness runs the loop. This file gives it what it asks for: the model (LazurOS's
 * `converse`, followed as a job), the apps (read and written with this person's own session,
 * through what they declare) and the person's yes. LazurOS is never handed a session, and
 * the model never reaches an app.
 *
 * The conversation lives in this page's memory only. Each step's job is deleted once it is
 * read, so what the assistant was shown of the board does not stay in LazurOS either.
 */
import { useEffect, useRef, useState } from 'react';
import { buildCatalog, runTurn, type Catalog, type HarnessEvent, type Message, type Proposal, type Undo } from '@jkos/harness';
import { fetchCapabilities, fetchDatasets, followJob, readDataset, suiteApps, type AppId, type ReadParams, type SuiteApp } from '@jkos/weave';
import { ChatCard, type ChatLine } from '@jkos/widget-render';
import { command } from '../lib/command';

const AI: AppId = 'lazuros';
type Model = 'standard' | 'uncensored';
type Line = ChatLine;

/** Kept while the page is open, so moving the card or changing rooms does not lose it. */
const kept: { history: Message[]; lines: Line[]; seen: Map<string, string>; undo: Undo[]; model: Model } = { history: [], lines: [], seen: new Map(), undo: [], model: 'standard' };

const IDEAS = ['What does this week look like?', 'Move everything overdue to tomorrow', 'Continue my audiobook', 'What is in the news?'];

/** Every app the assistant may use: all that declare something, except the AI itself. */
async function loadCatalog(): Promise<Catalog> {
  const apps = (Object.values(suiteApps()) as SuiteApp[]).filter((a) => !a.ai && (a.datasetsPath || a.capabilitiesPath));
  return buildCatalog(await Promise.all(apps.map(async (a) => ({
    id: a.id, label: a.label, datasets: await fetchDatasets(a.id as AppId), capabilities: await fetchCapabilities(a.id as AppId),
  }))));
}

function now() {
  const d = new Date(), two = (n: number) => String(n).padStart(2, '0');
  return {
    day: `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())}`,
    weekday: d.toLocaleDateString('en-US', { weekday: 'long' }), time: `${two(d.getHours())}:${two(d.getMinutes())}`,
  };
}

/** One value as the person reads it in the question. A date says its weekday and its year. */
function shown(type: string | undefined, v: unknown): string {
  if (type === 'date' && typeof v === 'string') {
    return new Date(`${v}T12:00:00`).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short', year: 'numeric' }) + (v < now().day ? ' (past)' : '');
  }
  if (v === null) return 'none';
  if (typeof v === 'boolean') return v ? 'yes' : 'no';
  return typeof v === 'object' ? JSON.stringify(v) : String(v);
}

type Field = { label: string; value: string };
/** The question: which rows, and what each will hold. The same change to many rows is said once
 *  beside all their names; different changes get a line each. Nothing is ever left out. */
function question(p: Proposal, declared: { name: string; label?: string; type: string }[]): { subject: string | null; fields: Field[] } {
  const fieldsOf = (c: Proposal['changes'][number]) => Object.entries(c.body).filter(([k]) => k !== 'id' || !c.subject).map(([k, v]) => {
    const f = declared.find((x) => x.name === k);
    return { label: f?.label ?? k.replace(/_/g, ' '), value: c.shown[k] ?? shown(f?.type, v) };
  });
  const each = p.changes.map((c) => ({ subject: c.subject, fields: fieldsOf(c) })), [first] = each;
  if (each.length === 1) return first;
  if (each.every((e) => e.subject && JSON.stringify(e.fields) === JSON.stringify(first.fields))) return { subject: each.map((e) => e.subject).join(', '), fields: first.fields };
  return { subject: null, fields: each.map((e, i) => ({ label: e.subject ?? String(i + 1), value: e.fields.map((f) => (e.subject || e.fields.length > 1 ? `${f.label}: ${f.value}` : f.value)).join(', ') })) };
}

export function AssistantBody() {
  const [lines, setLines] = useState<Line[]>(kept.lines);
  const [model, setModel] = useState<Model>(kept.model);
  const [q, setQ] = useState('');
  const [status, setStatus] = useState<string | null>(null);   // null: not working
  const [ask, setAsk] = useState<{ p: Proposal; subject: string | null; fields: Field[]; answer: (yes: boolean) => void } | null>(null);
  const stop = useRef<AbortController | null>(null);

  const add = (l: Line) => { kept.lines = [...kept.lines, l]; setLines(kept.lines); };
  // A card taken off the page stops working; an open question counts as no.
  useEffect(() => () => stop.current?.abort(), []);

  async function think({ messages, tools }: { messages: Message[]; tools: unknown[] }) {
    setStatus('Thinking…');
    const sent = await command(AI, 'converse', { messages, tools, model: kept.model });
    if (!sent.ok) throw new Error(sent.error ?? 'LazurOS did not answer');
    const id = String((sent.data as { job_id: string }).job_id);
    try {
      const o = await followJob(AI, id, {
        signal: stop.current?.signal, intervalMs: 350, maxIntervalMs: 2000,
        onUpdate: (u) => setStatus(u.status === 'WAITING' ? 'Waiting for the PC, which is in use or restarting…' : u.status === 'PENDING' ? 'Waiting in line…' : 'Thinking…'),
      });
      if (o.phase !== 'done') throw new Error(o.error ?? 'LazurOS did not answer');
      return o.result as { content: string; tool_calls?: { name: string; arguments: Record<string, unknown> }[] };
    } finally {
      void command(AI, 'deleteJob', { id });
    }
  }

  async function send(text: string) {
    if (status !== null || !text.trim()) return;
    setQ('');
    add({ who: 'you', text: text.trim() });
    setStatus('Thinking…');
    const ctl = (stop.current = new AbortController());
    try {
      const catalog = await loadCatalog();
      const r = await runTurn({
        catalog, history: kept.history, text: text.trim(), now: now(), seen: kept.seen, undo: kept.undo, signal: ctl.signal, think,
        async read(app, dataset, params) {
          const d = await readDataset(app as AppId, dataset, params as ReadParams);
          return d.state === 'ready' || d.state === 'empty' ? { data: d.data } : { error: d.error ?? d.state };
        },
        async act(app, action, body) {
          const c = await command(app as AppId, action, body);
          return { ok: c.ok, data: c.data, error: c.error };
        },
        confirm: (p) => new Promise((resolve) => {
          const declared = (catalog.get(p.app)?.capabilities.get(p.action) as { body?: { name: string; label?: string; type: string }[] } | undefined)?.body ?? [];
          const answer = (yes: boolean) => { ctl.signal.removeEventListener('abort', no); setAsk(null); resolve(yes); };
          const no = () => answer(false);
          ctl.signal.addEventListener('abort', no);
          setStatus('Waiting for you');
          setAsk({ p, ...question(p, declared), answer });
        }),
        onEvent(e: HarnessEvent) {
          if (e.type === 'read') { setStatus(`Reading ${e.label}…`); add({ who: 'step', text: `Read ${e.label}` }); }
          if (e.type === 'act') setStatus('Saving…');
          if (e.type === 'done') add({ who: 'done', text: e.text ?? e.label ?? '' });
          if (e.type === 'declined') add({ who: 'step', text: `Not done: ${e.label}` });
        },
      });
      kept.history = r.history;
      add({ who: 'it', text: r.answer });
    } catch (e) {
      add(ctl.signal.aborted ? { who: 'step', text: 'Stopped' } : { who: 'error', text: e instanceof Error ? e.message : String(e) });
    } finally {
      setAsk(null); setStatus(null); stop.current = null;
    }
  }

  const clear = () => { Object.assign(kept, { history: [], lines: [], seen: new Map(), undo: [] }); setLines([]); };
  const pickModel = () => { kept.model = model === 'standard' ? 'uncensored' : 'standard'; setModel(kept.model); };

  return (
    <ChatCard eyebrow="ASSISTANT" source="LAZUROS" ideas={IDEAS} lines={lines} status={status} draft={q}
      ask={ask && { title: `${ask.p.label} · ${ask.p.appLabel}${ask.p.changes.length > 1 ? ` · ${ask.p.changes.length}` : ''}`, subject: ask.subject, fields: ask.fields, destructive: ask.p.destructive, answer: ask.answer }}
      onDraft={setQ} onSend={(t) => void send(t)} onStop={() => stop.current?.abort()} onClear={clear}
      toggle={{ label: model === 'standard' ? 'STANDARD MODEL' : 'UNFILTERED MODEL', on: model === 'uncensored', press: pickModel }} />
  );
}
