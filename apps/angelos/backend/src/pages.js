'use strict';
// pages.js — the text of an article, from the outlets that let a reader have it. Read for one report
// and dropped: only the report and its short quotes are kept.
//
// Two rules hold every request. It goes only to a host in OPEN, redirects included, so no feed can
// aim this server at the home network. And robots.txt is obeyed, so a page an outlet keeps from
// automated readers is left alone.
const { OPEN } = require('./sources');
const { text, readBody, AGENT } = require('./feeds');

const allowedHost = (source, url) => {
  const u = new URL(url);
  return u.protocol === 'https:' && !u.port && (OPEN[source] ?? []).some((d) => u.hostname === d || u.hostname.endsWith(`.${d}`));
};

async function get(source, url, max) {
  for (let hop = 0; hop < 4; hop++) {
    if (!allowedHost(source, url)) throw new Error('not a host this outlet uses');
    const r = await fetch(url, { redirect: 'manual', headers: { 'user-agent': AGENT, accept: 'text/html, text/plain' }, signal: AbortSignal.timeout(8000) });
    if (r.status >= 300 && r.status < 400 && r.headers.get('location')) { await r.body?.cancel(); url = new URL(r.headers.get('location'), url).href; continue; }
    return { status: r.status, body: r.ok ? await readBody(r, max) : (await r.body?.cancel(), '') };
  }
  throw new Error('too many redirects');
}

/** May everyone (`*`) read this path? The longest rule that fits wins, as the standard says. PURE. */
function robotsAllow(robots, path) {
  let mine = false, reading = false, best = { n: -1, ok: true };
  for (const raw of robots.split('\n')) {
    const m = /^\s*(user-agent|allow|disallow)\s*:\s*(.*?)\s*(?:#.*)?$/i.exec(raw);
    if (!m) continue;
    const key = m[1].toLowerCase(), v = m[2];
    if (key === 'user-agent') { if (reading) mine = reading = false; if (v === '*') mine = true; continue; }
    reading = true;
    if (!mine || !v || v.length > 300) continue;
    const parts = v.replace(/\$$/, '').split('*');
    let at = 0, fits = path.startsWith(parts[0]);
    for (const p of parts) { const i = path.indexOf(p, at); if (i < 0) { fits = false; break; } at = i + p.length; }
    if (v.endsWith('$') && at !== path.length) fits = false;
    if (fits && (v.length > best.n || (v.length === best.n && key === 'allow'))) best = { n: v.length, ok: key === 'allow' };
  }
  return best.ok;
}

const JUNK = /\b(all rights reserved|sign up|subscribe|newsletter|cookies?|javascript|advertisement|download the app|follow us|read more|click here|getty images|support provided by|listen to this article|terms of (use|service)|contributed to this report)\b/i;
/** The article's own paragraphs, up to `max` characters. PURE. */
function articleText(html, max = 4200) {
  let h = html.replace(/<(script|style|noscript|svg|nav|footer|aside|form|figure|header|button)\b[\s\S]*?<\/\1>/gi, ' ');
  const main = h.search(/<article\b/i) >= 0 ? h.search(/<article\b/i) : h.search(/<main\b/i);
  if (main > 0) h = h.slice(main);
  const out = [], seen = new Set();
  let n = 0;
  for (const chunk of h.split(/<p\b[^>]*>/i).slice(1)) {
    const p = text(chunk.split(/<\/p>|<(?:div|section|h[1-6]|ul|ol|table|article)\b/i)[0], 1500);
    if (p.length < 50 || JUNK.test(p) || seen.has(p)) continue;
    seen.add(p);
    if (n + p.length > max) break;
    out.push(p); n += p.length;
  }
  return out;
}

const robots = new Map();   // origin → { at, text }
async function readPage(source, url) {
  const { origin, pathname, search } = new URL(url);
  let r = robots.get(origin);
  if (!r || Date.now() - r.at > 86_400_000) {
    const got = await get(source, `${origin}/robots.txt`, 500_000);
    r = { at: Date.now(), text: got.status >= 500 ? 'User-agent: *\nDisallow: /' : got.body };
    robots.set(origin, r);
  }
  if (!robotsAllow(r.text, pathname + search)) return [];
  const got = await get(source, url, 4_000_000);
  return got.status === 200 ? articleText(got.body) : [];
}

module.exports = { readPage, articleText, robotsAllow, allowedHost };
