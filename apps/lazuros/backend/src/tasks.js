'use strict';
// tasks.js — what the model proposes, checked before anyone sees it. The model's JSON has
// the right outline (the schema constrains it) but its values are still a guess: '3pm' for a
// time, the 31st of February for a date. A bad value is dropped and the task kept.
const MAX_ITEMS = 100;
const MAX_TITLE = 200;
const MAX_NOTES = 2000;

const line = (v, max) => (typeof v === 'string' ? v.replace(/\s+/g, ' ').trim().slice(0, max) : '');

function cleanDate(v) {
  if (typeof v !== 'string') return null;
  const m = /^(\d{4}-\d{2}-\d{2})(?:$|T)/.exec(v.trim());
  if (!m) return null;
  const d = new Date(`${m[1]}T00:00:00Z`);
  return !Number.isNaN(d.getTime()) && d.toISOString().slice(0, 10) === m[1] ? m[1] : null;
}

function cleanTime(v) {
  if (typeof v !== 'string') return null;
  const m = /^(\d{1,2})(?::(\d{2}))?(?::\d{2})?\s*([ap])?\.?(?:m\.?)?$/i.exec(v.trim());
  if (!m || (m[2] === undefined && !m[3])) return null;   // a bare '15' is not a time
  let h = Number(m[1]);
  const min = Number(m[2] ?? 0);
  if (m[3]) {
    if (h < 1 || h > 12) return null;
    h = (h % 12) + (m[3].toLowerCase() === 'p' ? 12 : 0);
  }
  return h < 24 && min < 60 ? `${String(h).padStart(2, '0')}:${String(min).padStart(2, '0')}` : null;
}

/** The model's items as BeigeBoard's importItems takes them. `depth` levels, no more. */
function cleanItems(raw, depth = 1, left = { n: MAX_ITEMS }) {
  const out = [];
  for (const it of Array.isArray(raw) ? raw : []) {
    const title = line(it?.title, MAX_TITLE);
    if (!title) continue;
    if (left.n-- <= 0) break;
    const item = { title };
    const notes = typeof it.notes === 'string' ? it.notes.trim().slice(0, MAX_NOTES) : '';
    if (notes) item.notes = notes;
    const due = cleanDate(it.due_date);
    if (due) item.due_date = due;
    const time = cleanTime(it.scheduled_time);
    if (due && time) item.scheduled_time = time;
    if (depth > 1) {
      const children = cleanItems(it.children, depth - 1, left);
      if (children.length) item.children = children;
    }
    out.push(item);
  }
  return out;
}

module.exports = { cleanItems, cleanDate, cleanTime };
