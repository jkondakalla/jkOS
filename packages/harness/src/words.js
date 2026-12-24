// words.js — what a person (or a small model) says, turned into what an app stores.
//
// Models are poor at arithmetic on dates and at copying ids, and good at repeating words. So
// "friday", "6pm" and "the dentist" are accepted wherever a date, a time or a row is meant,
// and worked out here. Pure; every guess it makes is one the person sees before it is saved.

export const REAL_DAY = (v) => /^\d{4}-\d{2}-\d{2}$/.test(v) && !Number.isNaN(Date.parse(`${v}T00:00:00Z`)) && new Date(`${v}T00:00:00Z`).toISOString().slice(0, 10) === v;

const DAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday'];
const MONTHS = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december'];
const NUMBERS = { a: 1, an: 1, one: 1, two: 2, three: 3, four: 4, five: 5, six: 6, seven: 7, eight: 8, nine: 9, ten: 10 };
const at = (day) => Date.parse(`${day}T00:00:00Z`);
const iso = (ms) => new Date(ms).toISOString().slice(0, 10);
export const addDays = (day, n) => iso(at(day) + n * 86400_000);
export const daysBetween = (from, to) => Math.round((at(to) - at(from)) / 86400_000);
const weekday = (day) => new Date(at(day)).getUTCDay();
const named = (list, s) => (s.length < 3 ? -1 : list.findIndex((x) => x.startsWith(s) || (s === 'sept' && x === 'september') || (s === 'thurs' && x === 'thursday')));

/** The next day after `today` with the month and day of `past`. */
export const nextOne = (today) => (past) => {
  for (let y = Number(today.slice(0, 4)); ; y++) {
    const d = `${y}${past.slice(4)}`;
    if (d >= today && REAL_DAY(d)) return d;
  }
};

function addMonths(day, n) {
  const [y, m, d] = day.split('-').map(Number);
  const last = new Date(Date.UTC(y, m - 1 + n + 1, 0));
  return iso(Date.UTC(last.getUTCFullYear(), last.getUTCMonth(), Math.min(d, last.getUTCDate())));
}

/** A day in words as YYYY-MM-DD, or null. A month and day without a year is the coming one,
 *  or with `near` (looking back is as likely) the closest one. */
export function dayOf(said, today, { near = false } = {}) {
  if (typeof said !== 'string') return null;
  const s = said.toLowerCase().replace(/\(.*?\)/g, ' ').replace(/[,.]/g, ' ').replace(/\b(on|by|the|due|of)\b/g, ' ').replace(/(\d)(st|nd|rd|th)\b/g, '$1').replace(/\s+/g, ' ').trim();
  const stamp = s.match(/^(\d{4}-\d{2}-\d{2})(?:$|[t ])/);
  if (stamp) return REAL_DAY(stamp[1]) ? stamp[1] : null;
  if (['today', 'tonight', 'now', 'this evening', 'this afternoon', 'this morning'].includes(s)) return today;
  if (/^(tomorrow|tomorow|tommorow|tommorrow|tmrw)( (morning|afternoon|evening|night))?$/.test(s)) return addDays(today, 1);
  if (s === 'yesterday') return addDays(today, -1);
  if (s === 'day after tomorrow') return addDays(today, 2);
  if (s === 'next week') return addDays(today, 7);
  if (s === 'next month') return addMonths(today, 1);
  if (/^(this )?weekend$/.test(s)) return addDays(today, (6 - weekday(today) + 7) % 7);
  if (/^end (this )?month$/.test(s)) return addDays(addMonths(`${today.slice(0, 8)}01`, 1), -1);

  let m = s.match(/^(?:in )?(\w+) (day|week|month)s?( ago| from now| from today)?$/);
  const n = m && (NUMBERS[m[1]] ?? (/^\d{1,3}$/.test(m[1]) ? Number(m[1]) : null));
  if (n) {
    const by = / ago/.test(m[3] ?? '') ? -n : n;
    return m[2] === 'month' ? addMonths(today, by) : addDays(today, by * (m[2] === 'week' ? 7 : 1));
  }

  m = s.match(/^(?:(this|next|coming|last) )?([a-z]+)$/);
  const w = m ? named(DAYS, m[2].replace(/days$/, 'day')) : -1;
  if (w >= 0) {
    const ahead = (w - weekday(today) + 7) % 7;
    if (m[1] === 'last') return addDays(today, ahead - 7);
    // "next friday" said on a Tuesday is the one of next week; "friday" is the coming one.
    if (m[1] === 'next') return addDays(today, 7 - ((weekday(today) + 6) % 7) + ((w + 6) % 7));
    return addDays(today, ahead || (m[1] === 'this' ? 0 : 7));
  }

  let y, mo, d;
  if ((m = s.match(/^([a-z]+) (\d{1,2})(?: (\d{4}))?$/)) && named(MONTHS, m[1]) >= 0) [mo, d, y] = [named(MONTHS, m[1]) + 1, m[2], m[3]];
  else if ((m = s.match(/^(\d{1,2}) ([a-z]+)(?: (\d{4}))?$/)) && named(MONTHS, m[2]) >= 0) [d, mo, y] = [m[1], named(MONTHS, m[2]) + 1, m[3]];
  else if ((m = s.match(/^(\d{1,2})\/(\d{1,2})(?:\/(\d{4}))?$/))) [mo, d, y] = [m[1], m[2], m[3]];
  else return null;
  const two = (v) => String(v).padStart(2, '0');
  const make = (year) => { const v = `${year}-${two(mo)}-${two(d)}`; return REAL_DAY(v) ? v : null; };
  if (y) return make(y);
  const all = [-1, 0, 1, 2, 3, 4].map((k) => make(Number(today.slice(0, 4)) + k)).filter(Boolean);
  if (near) return all.sort((a, b) => Math.abs(daysBetween(today, a)) - Math.abs(daysBetween(today, b)))[0] ?? null;
  return all.find((v) => v >= today) ?? null;
}

/** A stretch of days in words as { from, to } (either may be missing: no end), or null.
 *  Weeks start on Monday. "overdue" is every day before today; what is done is the reader's. */
export function spanOf(said, today) {
  if (typeof said !== 'string') return null;
  const s = said.toLowerCase().replace(/[_-]+(?=[a-z])/g, ' ').replace(/\b(the|in|during|for|on|coming)\b/g, ' ').replace(/\s+/g, ' ').trim();
  const monday = addDays(today, -((weekday(today) + 6) % 7)), week = (n) => ({ from: addDays(monday, 7 * n), to: addDays(monday, 7 * n + 6) });
  const month = (n) => { const from = addMonths(`${today.slice(0, 8)}01`, n); return { from, to: addDays(addMonths(from, 1), -1) }; };
  if (/^(overdue|late|past due|past|before today)$/.test(s)) return { to: addDays(today, -1), overdue: true };
  if (/^(upcoming|future|later|from now on|soon|after today)$/.test(s)) return { from: s === 'after today' ? addDays(today, 1) : today };
  if (/^(rest of )?(this )?week$/.test(s)) return /^rest/.test(s) ? { ...week(0), from: today } : week(0);
  if (s === 'next week') return week(1);
  if (s === 'last week') return week(-1);
  if (/^(this )?weekend$/.test(s)) return { from: addDays(monday, 5), to: addDays(monday, 6) };
  if (s === 'next weekend') return { from: addDays(monday, 12), to: addDays(monday, 13) };
  if (/^(rest of )?(this )?month$/.test(s)) return /^rest/.test(s) ? { ...month(0), from: today } : month(0);
  if (s === 'next month') return month(1);
  if (s === 'last month') return month(-1);
  const m = s.match(/^(next|last|past) (\w+) (day|week)s?$/), n = m && (NUMBERS[m[2]] ?? Number(m[2]));
  if (n > 0) { const far = n * (m[3] === 'week' ? 7 : 1); return m[1] === 'next' ? { from: today, to: addDays(today, far) } : { from: addDays(today, -far), to: today }; }
  const two = s.match(/^(.+?) (?:to|until|through|and|\.\.) (.+)$/);
  if (two) { const from = dayOf(two[1], today, { near: true }), to = dayOf(two[2], today, { near: true }); if (from && to && from <= to) return { from, to }; }
  const day = dayOf(s, today, { near: true });
  return day ? { from: day, to: day } : null;
}

/** A time in words as HH:MM, or null. A bare "6" is refused: morning or evening is a guess. */
export function timeOf(said) {
  if (typeof said !== 'string') return null;
  const s = said.toLowerCase().replace(/\bat\b|\./g, '').replace(/\s+/g, '');
  if (s === 'noon' || s === 'midday') return '12:00';
  if (s === 'midnight') return '00:00';
  if (/^([01]\d|2[0-3])[0-5]\d$/.test(s)) return `${s.slice(0, 2)}:${s.slice(2)}`;
  const m = s.match(/^(?:\d{4}-\d{2}-\d{2}t)?(\d{1,2})(?::(\d{2}))?(?::\d{2}(?:z|\d*)?)?(am|pm)?$/);
  if (!m || (!m[2] && !m[3])) return null;
  let h = Number(m[1]);
  if (m[3]) { if (h < 1 || h > 12) return null; h = (h % 12) + (m[3] === 'pm' ? 12 : 0); }
  return h < 24 && Number(m[2] ?? 0) < 60 ? `${String(h).padStart(2, '0')}:${m[2] ?? '00'}` : null;
}

/** How far a day is, for a reader that cannot count days: "Tue, in 7 days". */
export function whenIs(day, today) {
  const n = daysBetween(today, day);
  const far = n === 0 ? 'today' : n === 1 ? 'tomorrow' : n === -1 ? 'yesterday' : n > 0 ? `in ${n} days` : `${-n} days ago`;
  return `${DAYS[weekday(day)].slice(0, 3).replace(/^./, (c) => c.toUpperCase())}, ${far}`;
}

export function lengthOf(seconds) {
  const m = Math.round(seconds / 60);
  return seconds < 60 ? `${Math.round(seconds)} s` : m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`;
}

// ── Finding a row by what someone calls it ─────────────────────────────────────────────

export const plain = (s) => String(s ?? '').normalize('NFKD').replace(/[\u0300-\u036f'’]/g, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
/** Words that say what sort of thing is meant, never which one. */
const FILLER = new Set('a an the my this that to of for by from in on and with one ones stuff thing things task tasks todo item items reminder event song songs track tracks playlist album albums book audiobook'.split(' '));
export function wordsIn(s) {
  const all = plain(s).split(' ').filter(Boolean), kept = all.filter((w) => !FILLER.has(w));
  return kept.length ? kept : all;
}

/** Edit distance, given up on past `max`. Two swapped letters count once. */
function apart(a, b, max) {
  if (Math.abs(a.length - b.length) > max) return max + 1;
  let before = [], row = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const next = [i];
    for (let j = 1; j <= b.length; j++) {
      next[j] = Math.min(row[j] + 1, next[j - 1] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) next[j] = Math.min(next[j], before[j - 2] + 1);
    }
    before = row; row = next;
  }
  return row[b.length];
}
const stem = (w) => (w.length > 3 ? w.replace(/(ies|es|s)$/, '') : w);

/** How well one word is met by a text's words: 1 the word, 0.8 the start of one, 0.6 a typo. */
function meets(word, texts, typos) {
  let best = 0;
  for (const t of texts) {
    if (t === word || stem(t) === stem(word)) return 1;
    if (word.length > 2 && t.startsWith(word)) best = Math.max(best, 0.8);
    else if (typos && word.length > 3 && apart(word, t, word.length > 7 ? 2 : 1) <= (word.length > 7 ? 2 : 1)) best = Math.max(best, 0.6);
  }
  return best;
}

/**
 * The rows a few words could mean, best first.
 * @returns {{ row: object, score: number, whole: boolean }[]} `whole`: every word was met
 */
export function match(said, rows, textOf) {
  const words = wordsIn(said), wanted = plain(said);
  if (!words.length) return [];
  const pass = (typos) => rows.map((row) => {
    const text = textOf(row), has = text.map(plain);
    if (has.includes(wanted)) return { row, score: 3, whole: true };
    const texts = has.join(' ').split(' ').filter(Boolean);
    const met = words.map((w) => meets(w, texts, typos));
    return { row, score: met.reduce((a, b) => a + b, 0) / words.length, whole: met.every(Boolean) };
  }).filter((x) => x.whole || x.score >= 0.5);
  let found = pass(false);
  if (!found.some((x) => x.whole)) found = pass(true);
  return found.sort((a, b) => Number(b.whole) - Number(a.whole) || b.score - a.score);
}

/** The one name of `names` that was probably meant ("due" for due_date), or undefined. */
export function closest(said, names) {
  const s = plain(said).replaceAll(' ', ''), flat = [...names].map((n) => [n, plain(n).replaceAll(' ', '')]);
  if (!s) return undefined;
  for (const test of [(n) => n === s, (n) => s.length > 2 && (n.startsWith(s) || (n.length > 3 && s.startsWith(n))), (n) => s.length > 3 && apart(s, n, 1) <= 1]) {
    const hit = flat.filter(([, n]) => test(n));
    if (hit.length === 1) return hit[0][0];
    if (hit.length > 1) return undefined;
  }
  return undefined;
}
