'use strict';
// report.js — what the model wrote about its sources, held against those sources. A quote is
// somebody's exact words or it is not a quote, so each one is looked up, with its speaker beside it. A
// point keeps only the sources that share its words, and a figure no source gives takes its sentence
// with it. What fails is dropped, never repaired.
const MAX = { summary: 900, point: 500, note: 500, quote: 400, points: 7, quotes: 3 }, NEAR = 260;

const line = (v, max) => {
  const s = typeof v === 'string' ? v.replace(/\s+/g, ' ').trim() : '';
  if (s.length <= max) return s;
  const end = s.slice(0, max).search(/[.!?][^.!?]*$/);
  return end > 0 ? s.slice(0, end + 1) : `${s.slice(0, max - 1)}…`;
};
/** For comparing only: straight quotes, one kind of dash, single spaces. */
const plain = (s) => s.replace(/[‘’]/g, "'").replace(/[“”]/g, '"').replace(/[–—]/g, '-').replace(/\s+/g, ' ').toLowerCase();

/** { number: its text } for "[1] Name: headline" blocks. */
function sourcesOf(content) {
  const out = new Map();
  for (const block of content.split(/^(?=\[\d{1,3}\] )/m)) {
    const m = /^\[(\d{1,3})\] /.exec(block);
    if (m) out.set(Number(m[1]), plain(block));
  }
  return out;
}

const figures = (s) => (plain(s).match(/\d[\d,]*(?:\.\d+)?/g) ?? []).map((n) => n.replace(/,/g, '').replace(/^(\d+)\.0+$/, '$1'));
const telling = (s) => [...new Set(plain(s).match(/[a-z\u00c0-\u024f]{5,}/g) ?? [])].map((w) => w.slice(0, 6));
const SHARED = 0.4;   // of a point's longer words, how many a source must have to be cited for it
/** Is every figure in here one the sources gave? */
function figuresHold(s, sources) {
  const given = new Set([...sources].flatMap(figures));
  return figures(s).every((n) => given.has(n));
}

const NOTHING = /^(?:null|none|n\/a|nothing|no (?:contradictions?|differences?|disagreements?)\b.*)\.?$/i;
/** The model's own numbers do not belong in the text: the refs carry them. */
const unnumbered = (s) => s.replace(/\s*[[(](?:sources? )?\d{1,3}(?:\s*,\s*\d{1,3})*[\])]/gi, '');

function cleanReport(raw, content) {
  const sources = sourcesOf(content);
  const all = [...sources.values()];
  const says = (n, s) => { const w = telling(s); return !w.length || w.filter((x) => sources.get(n).includes(x)).length / w.length >= SHARED; };
  const arr = (v) => (Array.isArray(v) ? v : []);
  const note = (v) => { const s = unnumbered(line(v, MAX.note)); return NOTHING.test(s) || !figuresHold(s, all) ? '' : s; };
  const points = arr(raw?.points).map((p) => {
    const text = unnumbered(line(p?.text, MAX.point));
    return { text, refs: [...new Set(arr(p?.sources))].filter((n) => sources.has(n) && says(n, text)).sort((x, y) => x - y) };
  }).filter((p) => p.text && p.refs.length && figuresHold(p.text, p.refs.map((n) => sources.get(n)))).slice(0, MAX.points);
  const quotes = [];
  for (const q of arr(raw?.quotes)) {
    const words = line(q?.words, 5000).replace(/^["“'‘]+|["”'’]+$/g, '').trim(), who = line(q?.speaker, 80);
    if (words.length < 12 || words.length > MAX.quote || !who || quotes.length >= MAX.quotes) continue;
    const name = plain(who).split(' ').at(-1);
    // The speaker stands within a few lines of the words, or somebody else may have said them.
    const has = (n) => { const t = sources.get(n) ?? '', i = t.indexOf(plain(words)); return i >= 0 && t.slice(Math.max(0, i - NEAR), i + words.length + NEAR).includes(name); };
    // The right words under the wrong number are still those words: name the source that has them.
    const ref = has(q.source) ? q.source : [...sources.keys()].find(has);
    if (ref === undefined) continue;
    if (!quotes.some((o) => o.text === words)) quotes.push({ text: words, who, ref });
  }
  const summary = unnumbered(line(raw?.summary, MAX.summary)).split(/(?<=[a-z0-9)”"]{2}[.!?]) (?=[A-Z“"])/).filter((s) => figuresHold(s, all)).join(' ');
  return { summary, points, differ: note(raw?.differ), unclear: note(raw?.unclear), quotes };
}

module.exports = { cleanReport };
