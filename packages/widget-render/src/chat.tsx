// chat.tsx — a conversation in a card: the lines, one question to answer, and the box to type in.
//
// It only draws. Who answers, and what a yes does, is the host's (ORDECK's hud/Assistant.tsx).
import { useEffect, useRef, type FormEvent } from 'react';
import { Field } from '@jkos/ui';
import { CardHead, vars } from './render';

export type ChatLine = { who: 'you' | 'it' | 'step' | 'done' | 'error'; text: string };
export type ChatAsk = {
  title: string; subject?: string | null; fields: { label: string; value: string }[]; destructive?: boolean;
  answer: (yes: boolean) => void;
};

export function ChatCard({ eyebrow, source, ideas = [], lines, ask, status, draft, toggle, onDraft, onSend, onStop, onClear }: {
  eyebrow: string; source?: string;
  ideas?: string[];            // offered while nothing has been said
  lines: ChatLine[];
  ask: ChatAsk | null;         // a change waiting for a yes
  status: string | null;       // what it is doing; null when it waits for you
  draft: string;
  toggle?: { label: string; on: boolean; press: () => void };
  onDraft: (text: string) => void; onSend: (text: string) => void; onStop: () => void; onClear: () => void;
}) {
  const end = useRef<HTMLDivElement>(null);
  useEffect(() => { end.current?.scrollIntoView({ block: 'nearest' }); }, [lines, ask, status]);
  const submit = (e: FormEvent) => { e.preventDefault(); onSend(draft); };
  return (
    <div className="hud-card hud-w-chat">
      <CardHead eyebrow={eyebrow} source={source} />
      <div className="hud-chat-log" aria-live="polite">
        {!lines.length && ideas.map((i) => <button key={i} type="button" className="hud-chat-idea" onClick={() => onSend(i)}>{i}</button>)}
        {lines.map((l, i) => <p key={i} className={`hud-chat-line is-${l.who}`}>{l.text}</p>)}
        {ask && (
          <div className="hud-chat-ask" role="group" aria-label="Confirm this change">
            <span className="hud-chat-what">{ask.title}</span>
            {ask.subject && <span className="hud-chat-subject">{ask.subject}</span>}
            {ask.fields.length > 0 && <dl>{ask.fields.map((f) => <div key={f.label}><dt>{f.label}</dt><dd>{f.value}</dd></div>)}</dl>}
            <div className="hud-chat-row">
              <button type="button" className="hud-w-action" style={vars({ '--w-tone': `var(--color-${ask.destructive ? 'danger' : 'accent'})` })} onClick={() => ask.answer(true)}>{ask.destructive ? 'DELETE' : 'DO IT'}</button>
              <button type="button" className="hud-w-action" style={vars({ '--w-tone': 'var(--color-muted)' })} onClick={() => ask.answer(false)}>NO</button>
            </div>
          </div>
        )}
        {status && !ask && <p className="hud-p-note">{status}</p>}
        <div ref={end} />
      </div>
      <form className="hud-p-ask-bar" onSubmit={submit}>
        <Field value={draft} onChange={(e) => onDraft(e.target.value)} placeholder="Ask or tell…" aria-label="Your message" className="hud-p-ask-input" />
        {status === null
          ? <button type="submit" className="hud-w-action" style={vars({ '--w-tone': 'var(--color-accent)' })} disabled={!draft.trim()}>SEND</button>
          : <button type="button" className="hud-w-action" style={vars({ '--w-tone': 'var(--color-muted)' })} onClick={onStop}>STOP</button>}
      </form>
      <div className="hud-chat-row">
        {toggle && <button type="button" className="hud-chat-foot" onClick={toggle.press} disabled={status !== null} aria-pressed={toggle.on}>{toggle.label}</button>}
        {lines.length > 0 && status === null && <button type="button" className="hud-chat-foot" onClick={onClear}>CLEAR</button>}
      </div>
    </div>
  );
}
