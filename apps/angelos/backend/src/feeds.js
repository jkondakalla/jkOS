'use strict';
// feeds.js — RSS and Atom in, plain articles out. Everything here comes from strangers' servers:
// a feed is capped in size and time, only text survives, and only https links do.

const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', rsquo: '’', lsquo: '‘', rdquo: '”', ldquo: '“', mdash: '—', ndash: '–', hellip: '…', eacute: 'é' };
const point = (n) => (n > 0 && n <= 0x10ffff && !(n >= 0xd800 && n <= 0xdfff) ? String.fromCodePoint(n) : '');
const entities = (s) => s.replace(/&(?:#x([0-9a-f]{1,6})|#(\d{1,7})|([a-z]{2,8}));/gi, (m, hex, dec, name) => (hex ? point(parseInt(hex, 16)) : dec ? point(Number(dec)) : ENTITIES[name.toLowerCase()] ?? m));

/** Markup, however often it was escaped, down to one line of text. */
function text(raw, max) {
  let s = raw.replace(/<!\[CDATA\[|\]\]>/g, '');
  for (let i = 0; i < 2; i++) s = entities(s).replace(/<[^>]*>/g, ' ');
  s = entities(s).replace(/[\u0000-\u001f\u007f-\u009f\u200b-\u200f\u202a-\u202e\u2066-\u2069\s]+/g, ' ').trim();
  return s.length > max ? s.slice(0, s.lastIndexOf(' ', max)) + '…' : s;
}

/** The inside of the first <name>, by plain search: no pattern here can be made to run away. */
function tag(xml, name) {
  let at = 0;
  while ((at = xml.indexOf(`<${name}`, at)) >= 0) {
    const next = xml[at + name.length + 1];
    if (next === '>' || next === ' ' || next === '\n' || next === '\t') {
      const open = xml.indexOf('>', at), close = xml.indexOf(`</${name}>`, open);
      return open < 0 || close < 0 || xml[open - 1] === '/' ? '' : xml.slice(open + 1, close);
    }
    at += name.length;
  }
  return '';
}

function httpsUrl(raw) {
  try {
    const u = new URL(raw.trim());
    if (u.protocol === 'http:') u.protocol = 'https:';
    return u.protocol === 'https:' && !u.username && u.href.length <= 2000 ? u.href : null;
  } catch { return null; }
}
const ZONES = { EST: '-0500', EDT: '-0400', CST: '-0600', CDT: '-0500', PST: '-0800', PDT: '-0700' };
const when = (raw) => Date.parse(raw.trim().replace(/\b(E|C|P)[SD]T$/, (z) => ZONES[z]));

/* Round-ups name every story of the day, so they would tie unrelated ones together. */
const ROUNDUP = /\b(morning|evening|daily|weekend|news) (briefing|brief|wrap|digest|newsletter|quiz)\b|\bhow to watch\b|\bcrossword\b|\bhoroscope\b|\bwordle\b|\bconnections hints\b|\bcoupons?\b|\bpromo codes?\b/i;

/* Lowercase in a page's name too ("Middle East and north Africa"). */
const LITTLE = new Set('a an and as at but by for from in into is it its of off on or over per than the to up via vs with without north south east west'.split(' '));
/** Whether a title from Google News is a story's, not a topic or section page's ("U.S. News: Top U.S. News
 *  Today", "Baltimore Ravens"): those carry today's date as well. The outlets read there write a headline as
 *  a sentence, so it has a word of its own in lowercase; a page's name has none. PURE. */
function isHeadline(title) {
  const words = title.trim().split(/\s+/);
  return words.length >= 5 && words.some((w) => /^["'“‘(]*\p{Ll}/u.test(w) && !LITTLE.has(w.replace(/[^\p{L}]/gu, '')));
}

const attr = (el, name) => entities(new RegExp(`\\s${name}\\s*=\\s*(?:"([^"]{0,4000})"|'([^']{0,4000})')`, 'i').exec(el)?.slice(1).find((v) => v !== undefined) ?? '');
/* An outlet that warns of its own picture is believed. */
const GRAPHIC = /\bgraphic (content|image|photo|warning)|\b(viewer|reader)s? discretion\b/i;
const BEST_WIDTH = 1000;
/** The address of the picture an article comes with, or null: the one nearest BEST_WIDTH of those the feed
 *  offers as such, else the first in its text. Which hosts it may be fetched from is pictures.js's to say. PURE. */
function pictureOf(x) {
  if (GRAPHIC.test(x)) return null;
  const found = [];
  for (const m of x.matchAll(/<(media:content|media:thumbnail|enclosure)\s[^>]{1,6000}>/g)) {
    const url = httpsUrl(attr(m[0], 'url')), kind = `${attr(m[0], 'type')} ${attr(m[0], 'medium')}`, width = Number(attr(m[0], 'width')) || 0;
    if (!url || /video|audio/.test(kind) || /\.(m3u8|mp[34]|mov|gif|svg)(\?|$)/i.test(url) || (m[1] === 'enclosure' && !/image/.test(kind))) continue;
    found.push({ url, off: width ? Math.abs(width - BEST_WIDTH) : m[1] === 'media:thumbnail' ? 900 : 500 });
  }
  if (found.length) return found.sort((a, b) => a.off - b.off)[0].url;
  const img = /<img\s[^>]{1,6000}>/i.exec(entities(x.replace(/<!\[CDATA\[|\]\]>/g, '')))?.[0];
  return img ? httpsUrl(attr(img, 'src')) : null;
}

/** [{ title, summary, url, at, picture }] of one feed document. PURE. */
function parseFeed(xml, now = Date.now()) {
  const kind = xml.includes('<entry') && !xml.includes('<item') ? 'entry' : 'item';
  const out = [];
  let at = 0;
  while (out.length < 150 && (at = xml.indexOf(`<${kind}`, at)) >= 0) {
    if (!/[\s>]/.test(xml[at + kind.length + 1] ?? '')) { at += kind.length; continue; }   // <items> is not <item>
    const end = xml.indexOf(`</${kind}>`, at);
    if (end < 0) break;
    const x = xml.slice(at, end);
    at = end;
    let title = text(tag(x, 'title'), 240);
    const outlet = text(tag(x, 'source'), 80);
    if (outlet && title.endsWith(` - ${outlet}`)) title = title.slice(0, -outlet.length - 3);   // Google News adds it
    const url = httpsUrl(text(tag(x, 'link'), 4000) || entities(x.match(/<link\b[^>]{0,400}?\bhref=["']([^"']{1,2000})/)?.[1] ?? ''));
    const t = when(text(tag(x, 'pubDate') || tag(x, 'published') || tag(x, 'dc:date') || tag(x, 'updated'), 80));
    if (title.length < 16 || /^\w+\.? \d+, \d{4}$/.test(title) || !url || !Number.isFinite(t) || ROUNDUP.test(title) || (outlet && !isHeadline(title))) continue;
    const summary = outlet ? '' : text(tag(x, 'description') || tag(x, 'summary'), 320);
    out.push({ title, summary: summary === title ? '' : summary, url, at: Math.min(t, now), picture: pictureOf(x) });
  }
  return out;
}

const AGENT = 'NewsReader/1.0 (personal feed reader)';
const MAX_BYTES = 4_000_000;
/** A body as text, cut off at the cap. */
async function readBody(r, max = MAX_BYTES) {
  const parts = [];
  let size = 0;
  for await (const chunk of r.body) {
    size += chunk.length;
    if (size > max) throw new Error('sent too much');
    parts.push(chunk);
  }
  return Buffer.concat(parts).toString('utf8');
}

/** One feed over the network: { articles } | { same: true }, or it throws in plain words. */
async function readFeed(url, { etag, modified, timeoutMs = 10_000 } = {}) {
  const headers = { 'user-agent': AGENT, accept: 'application/rss+xml, application/atom+xml, application/xml, text/xml, */*;q=0.5' };
  if (etag) headers['if-none-match'] = etag;
  if (modified) headers['if-modified-since'] = modified;
  const r = await fetch(url, { headers, signal: AbortSignal.timeout(timeoutMs) });
  if (r.status === 304) return { same: true };
  if (!r.ok) { await r.body?.cancel(); throw new Error(`answered ${r.status}`); }
  const articles = parseFeed(await readBody(r));
  if (!articles.length) throw new Error('had no articles');
  return { articles, etag: r.headers.get('etag'), modified: r.headers.get('last-modified') };
}

module.exports = { parseFeed, pictureOf, isHeadline, readFeed, readBody, text, AGENT };
