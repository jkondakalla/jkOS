/**
 * workshop/DescribeCard.tsx — a card from a sentence, two ways.
 *
 * LazurOS drafts a simple one (one list, one number) on the home GPU. Claude writes any
 * card: "Copy for Claude" puts the whole brief on the clipboard (the vocabulary and what the
 * apps declare right now, @jkos/widgets/brief) and its answer is pasted into the file below.
 * Either way the result only lands in the text box, where both checks run on it.
 */
import { useState } from 'react';
import { fetchCapabilities, fetchDatasets, followJob, suiteApps, type AppId, type SuiteApp } from '@jkos/weave';
import { widgetBrief } from '@jkos/widgets/brief';
import { Field } from '@jkos/ui';
import { command } from '../lib/command';

const AI: AppId = 'lazuros';

async function declared() {
  const apps = (Object.values(suiteApps()) as SuiteApp[]).filter((a) => a.datasetsPath || a.capabilitiesPath);
  return Promise.all(apps.map(async (a) => ({ id: a.id, ai: !!a.ai, datasets: await fetchDatasets(a.id as AppId), capabilities: await fetchCapabilities(a.id as AppId) })));
}

export function DescribeCard({ aiEnabled, onDraft }: { aiEnabled: boolean; onDraft: (json: string) => void }) {
  const [text, setText] = useState('');
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);

  const draft = async () => {
    setBusy(true); setNote('Working on it. A sleeping computer takes a minute.');
    try {
      const datasets = (await declared()).filter((a) => !a.ai).flatMap((a) => (a.datasets?.datasets ?? [])
        // What a draft can show: a plain list that needs nothing filled in.
        .filter((d) => d.cardinality !== 'one' && d.item?.length && !/:\w/.test(d.path) && !(d.filters ?? []).some((f) => f.required))
        .map((d) => ({ app: a.id, dataset: d.id, label: d.label, fields: d.item!.map((f) => ({ name: f.name, type: f.type })), flags: (d.filters ?? []).filter((f) => f.type === 'boolean').map((f) => f.name) })));
      const sent = await command(AI, 'widget-generate', { description: text.trim(), datasets });
      if (!sent.ok) throw new Error(sent.error);
      const job = await followJob(AI, String((sent.data as { job_id: string }).job_id));
      if (job.phase !== 'done') throw new Error(job.error);
      onDraft(JSON.stringify((job.result as { spec: unknown }).spec, null, 2));
      setNote('Drafted below.');
    } catch (e) {
      setNote(e instanceof Error && e.message ? e.message : 'LazurOS did not answer.');
    } finally { setBusy(false); }
  };

  const copy = async () => {
    const docs = Object.fromEntries((await declared()).map((a) => [a.id, { datasets: a.datasets, capabilities: a.capabilities }]));
    try {
      await navigator.clipboard.writeText(widgetBrief({ docs, request: text }));
      setNote('Copied. Paste it to Claude, then paste its whole answer below.');
    } catch { setNote('The browser did not allow copying.'); }
  };

  return (
    <div className="wj-bar">
      <Field value={text} onChange={(e) => setText(e.target.value)} placeholder="Describe a card: audiobooks I have not finished, newest first" aria-label="Describe a card" className="wj-ask" />
      {aiEnabled && <button type="button" className="wj-btn" disabled={busy || !text.trim()} onClick={() => void draft()}>{busy ? 'Drafting…' : 'Draft with LazurOS'}</button>}
      <button type="button" className="wj-btn" onClick={() => void copy()}>Copy for Claude</button>
      {note && <span className="wj-hint" role="status">{note}</span>}
    </div>
  );
}
