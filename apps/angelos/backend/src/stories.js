'use strict';
// stories.js — which articles are about the same event, and what each side made of it. PURE: no
// database, no clock of its own, no network.
//
// Articles become weighted word lists (a word in few articles says more than one in many), and two
// groups join when their combined lists are close. No model: every link can be explained by words.

const STOP = new Set(('a about after again against all also am amid an and any are as at back be because been before being between both but by can could day days did do does down during each even ever every few first for from get gets getting go goes going had has have having he her here hers him his how i if in into is it its just last like live look make makes making man many may me more most much my new news no not now of off on once one only or other our out over own people per report reports s said same say says she should since so some still such t take takes than that the their them then there these they this those three through time to today told too top two under until up update updates us very via video want wants was watch way we week well were what when where which while who why will with woman work world would year years yet you your').split(' '));

/** Words, plainly stemmed: "tariffs" and "tariff" are one. */
function words(s) {
  const out = [];
  for (let w of s.toLowerCase().replace(/[’']s\b/g, '').replace(/[’'.]/g, '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').split(/[^a-z0-9]+/)) {
    if (w.length < 2 || STOP.has(w)) continue;
    if (w.length > 4) w = w.replace(/(?:ies)$/, 'y').replace(/(?:ing|ed|es|s)$/, '').replace(/(.)\1$/, '$1').replace(/e$/, '');
    out.push(w);
  }
  return out;
}

const WINDOW_MS = 72 * 3_600_000;
const PAIR = 0.3, GROUP = 0.36, APART_MS = 40 * 3_600_000;

/** articles: [{ id, title, summary, at, source }] → arrays of the same articles, one per story. */
function cluster(articles) {
  const n = articles.length, df = new Map();
  const bags = articles.map((a) => {
    const bag = new Map();
    const title = words(a.title);
    for (const w of title) bag.set(w, Math.min(4, (bag.get(w) ?? 0) + 3));
    for (const w of words(a.summary ?? '').slice(0, 28)) if (!bag.has(w)) bag.set(w, 1);
    for (const w of bag.keys()) df.set(w, (df.get(w) ?? 0) + 1);
    return bag;
  });
  const vec = bags.map((bag) => {
    let len = 0;
    for (const [w, k] of bag) { const v = k * Math.log(1 + n / df.get(w)); bag.set(w, v); len += v * v; }
    len = Math.sqrt(len) || 1;
    for (const [w, v] of bag) bag.set(w, v / len);
    return bag;
  });

  // Only articles that share a telling word are compared at all.
  const posts = new Map();
  const common = Math.max(40, n * 0.04);
  vec.forEach((v, i) => { for (const w of v.keys()) if (df.get(w) > 1 && df.get(w) <= common) (posts.get(w) ?? posts.set(w, []).get(w)).push(i); });
  const dot = (a, b) => { if (a.size > b.size) [a, b] = [b, a]; let s = 0; for (const [w, v] of a) { const o = b.get(w); if (o) s += v * o; } return s; };
  const pairs = [];
  for (let i = 0; i < n; i++) {
    const near = new Set();
    for (const w of vec[i].keys()) for (const j of posts.get(w) ?? []) if (j > i) near.add(j);
    for (const j of near) {
      if (Math.abs(articles[i].at - articles[j].at) > APART_MS) continue;
      const s = dot(vec[i], vec[j]);
      if (s >= PAIR) pairs.push([s, i, j]);
    }
  }
  pairs.sort((a, b) => b[0] - a[0] || a[1] - b[1] || a[2] - b[2]);

  const group = articles.map((_, i) => ({ sum: new Map(vec[i]), sq: 1, members: [i] }));
  for (const [, i, j] of pairs) {
    let a = group[i], b = group[j];
    if (a === b) continue;
    if (dot(a.sum, b.sum) / Math.sqrt(a.sq * b.sq) < GROUP) continue;
    if (a.members.length < b.members.length) [a, b] = [b, a];
    for (const [w, v] of b.sum) a.sum.set(w, (a.sum.get(w) ?? 0) + v);
    a.sq = dot(a.sum, a.sum);
    for (const m of b.members) { a.members.push(m); group[m] = a; }
  }
  return [...new Set(group)].map((g) => {
    const near = (m) => dot(vec[m], g.sum);
    return g.members.sort((x, y) => near(y) - near(x)).map((m) => articles[m]);   // the most typical one first
  });
}

/** Groups keep the id most of their articles had, so a story is still itself after a refresh. */
function keepIds(groups) {
  const taken = new Set();
  return groups.map((g) => ({ g, n: g.length })).sort((a, b) => b.n - a.n).map(({ g }) => {
    const votes = new Map();
    for (const a of g) if (a.story) votes.set(a.story, (votes.get(a.story) ?? 0) + 1);
    const id = [...votes].sort((a, b) => b[1] - a[1]).map(([s]) => s).find((s) => !taken.has(s))
      ?? g.map((a) => a.id).sort().find((s) => !taken.has(s));
    taken.add(id);
    return { id, articles: g };
  });
}

const side = (lean) => (lean == null ? null : lean < 0 ? 'left' : lean > 0 ? 'right' : 'center');

/**
 * One story, told. `lean(source)` and `repute(source)` come from the outlet table; `pool` is how many
 * outlets of each side are read, so a blind spot is a share of what COULD have covered it.
 */
function tell(story, { lean, repute, nameOf, pool, pictured = () => false }) {
  const one = new Map();   // one article per outlet: its most typical
  for (const a of story.articles) if (!one.has(a.source)) one.set(a.source, a);
  const outlets = [...one.values()].sort((a, b) => repute(a.source) - repute(b.source));
  const count = { left: 0, center: 0, right: 0 };
  for (const a of outlets) { const k = side(lean(a.source)); if (k) count[k]++; }
  const lead = outlets[0];
  // The headline's own outlet if it has a picture, else the next best that does.
  const seen = [...story.articles].sort((a, b) => repute(a.source) - repute(b.source)).find(pictured);
  const tally = new Map();
  for (const a of story.articles) if (a.section) tally.set(a.section, (tally.get(a.section) ?? 0) + 1);
  const l = count.left / pool.left, r = count.right / pool.right;
  return {
    id: story.id, title: lead.title, summary: outlets.find((a) => a.summary)?.summary ?? '', url: lead.url, source: nameOf(lead.source),
    at: Math.max(...story.articles.map((a) => a.at)), first_at: Math.min(...story.articles.map((a) => a.at)),
    section: [...tally].sort((a, b) => b[1] - a[1])[0]?.[0] ?? null,
    sources: outlets.length, ...count,
    missed: count.left >= 4 && r <= l / 4 ? 'right' : count.right >= 4 && l <= r / 4 ? 'left' : null,
    picture: seen ? { source: seen.source, name: nameOf(seen.source), url: seen.picture } : null,
    outlets, articles: story.articles,
  };
}

/** Wide coverage first, fading over the day. Games and shows give way to news. */
function weight(s, now) {
  const age = Math.max(0, now - s.at) / 3_600_000, old = Math.max(0, now - s.first_at) / 3_600_000;
  return s.sources ** 0.8 * (s.section === 'sports' || s.section === 'culture' ? 0.5 : 1) * Math.exp(-age / 12) * Math.exp(-old / 48);
}

/** Every word of the phrase is in the story. */
function mentions(story, phrase) {
  const want = words(phrase);
  if (!want.length) return false;
  return story.articles.some((a) => { const has = new Set(words(`${a.title} ${a.summary ?? ''}`)); return want.every((w) => has.has(w)); });
}

module.exports = { cluster, keepIds, tell, weight, mentions, side, words, WINDOW_MS };
