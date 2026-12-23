'use strict';
// reports.js — one story, summed up from its most reputable coverage.
//
// The words come from LazurOS (the suite's AI, on the person's own PC). It is asked with the
// person's own session, so every rule LazurOS has about them still holds and this app keeps no
// credential. Without it — no address, the PC in use or off, or turned off — the report is QUOTED: the
// outlets' own sentences, each with its name. A report always says which of the two it is.
const { SQL_NOW } = require('@jkos/weave/server');
const { readPage } = require('./pages');

const READ = 5, MATERIAL = 22_000, KEEP = 12;

/** The numbered sources a report is made from, best first: [{ n, source, title, url, text[] }]. */
async function gather(story, { repute, nameOf, isOpen, read = readPage }) {
  const best = [...story.outlets].sort((a, b) => repute(a.source) - repute(b.source)).slice(0, KEEP);
  // The best readable pages; the rest speak with their headline and the line their feed gave.
  const pages = [...story.outlets].filter((a) => isOpen(a.source)).sort((a, b) => repute(a.source) - repute(b.source)).slice(0, READ);
  const text = new Map(await Promise.all(pages.map(async (a) => [a.source, await read(a.source, a.url).catch(() => [])])));
  return [...new Set([...best, ...pages])].map((a, i) => ({
    n: i + 1, source: nameOf(a.source), title: a.title, url: a.url,
    text: text.get(a.source)?.length ? text.get(a.source) : a.summary ? [a.summary] : [],
  }));
}

function material(sources) {
  let out = '';
  for (const s of sources) {
    const block = `[${s.n}] ${s.source}: ${s.title}\n${s.text.join('\n')}\n\n`;
    if (out.length + block.length > MATERIAL) { out += `[${s.n}] ${s.source}: ${s.title}\n\n`; continue; }
    out += block;
  }
  return out.slice(0, MATERIAL + 1500);
}

const splitter = new Intl.Segmenter('en', { granularity: 'sentence' });
/** Sentences, whole ones: "the U.S. Treasury" is not two. */
function sentences(p) {
  const out = [];
  for (const { segment } of splitter.segment(p)) {
    if (/\b(?:[A-Z]\.|Mr\.|Mrs\.|Ms\.|Dr\.|Gen\.|Sen\.|Rep\.|Gov\.|Lt\.|St\.|No\.|Corp\.|Inc\.)\s*$/.test(out.at(-1) ?? '')) out[out.length - 1] += segment;
    else out.push(segment);
  }
  return out.map((s) => s.trim()).filter(Boolean);
}
/** No AI: the first two sentences of up to four outlets, as they wrote them. PURE. */
function quoted(sources) {
  const points = sources.filter((s) => s.text.length).slice(0, 4).map((s) => ({ text: sentences(s.text[0]).slice(0, 2).join(' ') || s.text[0], refs: [s.n] }));
  return { how: 'quoted', summary: points[0]?.text ?? '', points: points.slice(1), differ: '', unclear: '', quotes: [] };
}

function createReports({ db, lazurosUrl, table, pollMs = 1500, waitMs = 7 * 60_000 }) {
  const q = {
    get: db.prepare('SELECT body, outlets, written_at FROM reports WHERE story = ?'),
    put: db.prepare(`INSERT INTO reports (story, body, outlets) VALUES (?, ?, ?)
                     ON CONFLICT(story) DO UPDATE SET body = excluded.body, outlets = excluded.outlets, written_at = ${SQL_NOW}`),
  };
  const working = new Map();   // story id → 'gathering' | 'waiting' | 'writing'

  function saved(id) {
    const r = q.get.get(id);
    return r && { ...JSON.parse(r.body), outlets: r.outlets, written_at: r.written_at };
  }
  /** Worth writing again: the coverage has grown by half since, or it was only quoted. */
  const stale = (r, story, ai) => !r || (ai && r.how === 'quoted') || story.sources >= r.outlets * 1.5 + 1;

  async function write(content, token, note) {
    const call = async (path, init = {}) => {
      const r = await fetch(`${lazurosUrl}/api/${path}`, { ...init, signal: AbortSignal.timeout(15_000), headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
      if (!r.ok) throw new Error(`LazurOS answered ${r.status}`);
      return r.json();
    };
    const { job_id: job } = await call('write-report', { method: 'POST', body: JSON.stringify({ content }) });
    for (const end = Date.now() + waitMs; Date.now() < end;) {
      await new Promise((r) => setTimeout(r, pollMs));
      const [j] = await call(`jobs?job_id=${encodeURIComponent(job)}`);
      if (j?.status === 'DONE') return j.result;
      if (!j || j.status === 'FAILED') throw new Error(j?.error || 'LazurOS lost the job');
      note(j.status === 'WAITING' ? 'waiting' : 'writing');
    }
    throw new Error('LazurOS took too long');
  }

  /** Starts a report if one is due. Never waits for it. */
  function ask(story, { token, ai }) {
    const canWrite = ai && !!lazurosUrl && !!token;
    if (working.has(story.id) || !stale(saved(story.id), story, canWrite)) return;
    working.set(story.id, 'gathering');
    (async () => {
      const sources = await gather(story, table);
      const keep = (body) => q.put.run(story.id, JSON.stringify({ ...body, sources: sources.map(({ n, source, title, url }) => ({ n, source, title, url })) }), story.sources);
      if (!saved(story.id)) keep(quoted(sources));   // something to read while the other is written
      if (!canWrite) return;
      working.set(story.id, 'writing');
      const r = await write(material(sources), token, (s) => working.set(story.id, s));
      keep({ how: 'written', summary: r.summary, points: r.points, differ: r.differ, unclear: r.unclear, quotes: r.quotes });
    })().catch((e) => console.error(`[angelos] report ${story.id}: ${e.message}`)).finally(() => working.delete(story.id));
  }

  return { ask, saved, state: (id) => working.get(id) ?? 'idle', ai: !!lazurosUrl };
}

module.exports = { createReports, gather, material, quoted };
