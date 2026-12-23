'use strict';
// mixes.js — daily mixes: one per major group in what you listen to.
//
// Three choices make this different from "more of your top album":
//   · An ALBUM on repeat counts by its square root. Forty plays of one record are one strong
//     interest, not forty, so the groups follow the width of your listening.
//   · Two thirds of a mix is music you have not played lately or at all; the rest is the
//     familiar music that holds it together. At most two songs per artist, one per album, and
//     no song in two mixes.
//   · The day picks among good candidates, so tomorrow's mix is another one.
//
// Groups come from the sound (the embeddings). Without them they come from genre tags, and
// `basis` says so.
const { ORIGIN } = require('./space');
const { present, contentKeyAt, dot, standardise } = require('./queries');
const { AVOID, dislikes } = require('./taste');
const { interestsOf, fitTo, isSong } = require('./rank');
const { span, genreName } = require('./labels');

const DAY = 864e5;
const MAX_MIXES = 6;
const MIX_LENGTH = 30;
const FAMILIAR = 10;
/** Under this the variety limits loosen, a step at a time. */
const SHORT = 20;
/** Too little to find a group in: below this there are no mixes, not bad ones. */
const MIN_TRACKS = 12;
const MIN_ARTISTS = 4;
/** A group carries at least this share of your listening, over at least this many songs. One
 *  artist can be a group: that is where a mix has the most to add. */
const MIN_SHARE = 0.04;
const MIN_GROUP = 2;
/** Two groups closer than this (in stranger units, queries.js) are one group. */
const SAME_GROUP = 2.2;
const MAX_POINTS = 600;
/** How near a new song must be to its group, in stranger units: past 1 is a real neighbour.
 *  A short mix beats one padded with strangers. */
const NEAR = 1;

/** How many candidates the day may draw from, and how fast a lower rank fades. */
const POOL = 200;
const PER_POOL = 8;
/** A genre names a group only when at least this share of it has the tag. */
const NAMING_SHARE = 0.25;
const REACH = 60;

/** A repeatable random stream for one (listener, day, mix). */
function rng(seed) {
  let h = 2166136261;
  for (const c of seed) h = Math.imul(h ^ c.charCodeAt(0), 16777619);
  return () => {
    h = (h + 0x6d2b79f5) | 0;
    let t = Math.imul(h ^ (h >>> 15), 1 | h);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const artistAt = (space, i) => (space.meta.artist[i] || '').toLowerCase();

/** What was listened to, as weighted rows, with a repeated album damped. Skits and intros are
 *  out: they sound alike, so left in they become a "group" of their own. */
function listenedTo(space, taste) {
  const rows = [], byAlbum = new Map();
  for (const [id, p] of taste.plays) {
    const i = space.index.get(id);
    if (i == null || !isSong(space, i) || (taste.track.get(id) || 0) <= AVOID) continue;
    const row = { i, w: p.weight, last: p.last };
    rows.push(row);
    const k = space.meta.albumKey[i];
    byAlbum.set(k, (byAlbum.get(k) || 0) + p.weight);
  }
  for (const r of rows) r.w /= Math.sqrt(Math.max(1, byAlbum.get(space.meta.albumKey[r.i])));
  return rows.sort((a, b) => b.w - a.w || a.i - b.i).slice(0, MAX_POINTS);
}

function centreOf(space, rows) {
  const c = new Float32Array(space.dim);
  for (const r of rows) {
    const off = r.i * space.dim;
    for (let d = 0; d < space.dim; d++) c[d] += r.w * space.matrix[off + d];
  }
  let n = 0;
  for (const x of c) n += x * x;
  n = Math.sqrt(n) || 1;
  for (let d = 0; d < c.length; d++) c[d] /= n;
  return c;
}

/** Groups by sound: k-means on the sphere, started from the heaviest track and then from
 *  whatever is least like the groups so far. No randomness, so a group is stable from day to
 *  day while your listening is. */
function groupBySound(space, rows) {
  let centres = [centreOf(space, [rows[0]])];
  while (centres.length < Math.min(MAX_MIXES + 2, rows.length)) {
    let far = null, worst = -Infinity;
    for (const r of rows) {
      const near = Math.max(...centres.map((c) => dot(space.matrix, space.dim, r.i, c)));
      const score = (1 - near) * Math.sqrt(r.w);
      if (score > worst) { worst = score; far = r; }
    }
    centres.push(centreOf(space, [far]));
  }
  let groups = [];
  const assign = () => {
    groups = centres.map(() => []);
    for (const r of rows) {
      let best = 0, s = -Infinity;
      centres.forEach((c, g) => { const v = dot(space.matrix, space.dim, r.i, c); if (v > s) { s = v; best = g; } });
      groups[best].push(r);
    }
    groups = groups.filter((g) => g.length);
    centres = groups.map((g) => centreOf(space, g));
  };
  for (let n = 0; n < 12; n++) assign();
  // Merge the closest pair until every group sounds like its own thing.
  while (groups.length > 1) {
    let a = 0, b = 1, top = -Infinity;
    for (let x = 0; x < centres.length; x++) for (let y = x + 1; y < centres.length; y++) {
      const v = dot(centres[x], space.dim, 0, centres[y]);
      if (v > top) { top = v; a = x; b = y; }
    }
    if (standardise(space, top) < (space.calibration ? SAME_GROUP : 0.9)) break;
    groups[a] = [...groups[a], ...groups[b]].sort((x, y) => y.w - x.w);
    groups.splice(b, 1);
    centres = groups.map((g) => centreOf(space, g));
  }
  return groups;
}

function groupByGenre(space, rows) {
  const by = new Map();
  for (const r of rows) {
    const g = String(space.meta.genres[r.i]?.[0] || '').toLowerCase();
    if (!g) continue;
    if (!by.has(g)) by.set(g, []);
    by.get(g).push(r);
  }
  return [...by.values()];
}

const weightOf = (g) => g.reduce((s, r) => s + r.w, 0);

function topBy(rows, keyOf) {
  const m = new Map();
  for (const r of rows) { const k = keyOf(r); if (k) m.set(k, (m.get(k) || 0) + r.w); }
  return [...m.entries()].sort((a, b) => b[1] - a[1]).map(([k]) => k);
}

/** What could go in a mix, best first: near the group's sound and ranked by how well it fits
 *  the artists in it (rank.js), or sharing its genre. */
function candidates(space, group, basis) {
  const out = [];
  if (basis === 'sound') {
    const c = centreOf(space, group), fit = fitTo(space, interestsOf(space, group));
    for (let i = 0; i < space.n; i++) {
      if (space.origin[i] === ORIGIN.NONE) continue;
      const near = standardise(space, dot(space.matrix, space.dim, i, c));
      if (near >= NEAR || !space.calibration) out.push([i, fit(i)]);
    }
  } else {
    const weight = new Map(), total = weightOf(group);
    for (const r of group) for (const g of space.meta.genres[r.i]) {
      const k = String(g).toLowerCase();
      weight.set(k, (weight.get(k) || 0) + r.w / total);
    }
    for (let i = 0; i < space.n; i++) {
      let s = 0;
      for (const g of space.meta.genres[i]) s += weight.get(String(g).toLowerCase()) || 0;
      if (s > 0) out.push([i, s]);
    }
  }
  return out.sort((a, b) => b[1] - a[1] || a[0] - b[0]).slice(0, 1500);
}

function buildMix(space, taste, group, { basis, random, used, now }) {
  const artists = new Map(), albums = new Map();
  let perArtist = 2, perAlbum = 1;
  const fits = (i) => {
    const a = artistAt(space, i);
    return !used.has(contentKeyAt(space, i)) && (artists.get(a) || 0) < perArtist && (albums.get(space.meta.albumKey[i]) || 0) < perAlbum;
  };
  const take = (list, i) => {
    used.add(contentKeyAt(space, i));
    albums.set(space.meta.albumKey[i], (albums.get(space.meta.albumKey[i]) || 0) + 1);
    artists.set(artistAt(space, i), (artists.get(artistAt(space, i)) || 0) + 1);
    list.push(i);
  };
  // Weighted draws: a good candidate usually wins, and not every day.
  const draw = (rows, n) => {
    const picked = [];
    for (const [i] of rows.map(([i, w]) => [i, Math.pow(random(), 1 / Math.max(1e-6, w))]).sort((a, b) => b[1] - a[1])) {
      if (picked.length >= n) break;
      if (fits(i)) take(picked, i);
    }
    return picked;
  };

  // Familiar: yours, but not what you played today or yesterday.
  const familiar = draw(group.filter((r) => now - r.last > 1.5 * DAY).map((r) => [r.i, r.w]), FAMILIAR);
  const perPool = new Map();
  const unwanted = dislikes(space, taste);
  const pool = candidates(space, group, basis)
    .filter(([i]) => {
      if (!isSong(space, i)) return false;
      const p = taste.plays.get(space.ids[i]);
      if ((p && now - p.last <= 60 * DAY) || (taste.track.get(space.ids[i]) || 0) <= AVOID) return false;
      // An artist's best few only, or five deep catalogues are the whole pool.
      const a = artistAt(space, i), had = perPool.get(a) || 0;
      perPool.set(a, had + 1);
      return had < PER_POOL;
    })
    .slice(0, POOL)
    .map(([i], rank) => [i, Math.exp(-rank / REACH + (taste.artist.get(artistAt(space, i)) || 0) - 2 * unwanted(i))]);
  const fresh = draw(pool, MIX_LENGTH - familiar.length);
  // A library with few albums of this sound: more from each, rather than a stub or strangers.
  while (familiar.length + fresh.length < SHORT && perAlbum < 4) {
    perAlbum++; perArtist += 2;
    fresh.push(...draw(pool, SHORT - familiar.length - fresh.length));
  }

  return sequence(space, familiar, fresh);
}

/** The playing order: one you know, then two you may not, each the closest in sound to the one
 *  before, and no artist twice in a row while there is a choice. */
function sequence(space, familiar, fresh) {
  const order = [], left = { true: [...fresh], false: [...familiar] };
  while (left.true.length || left.false.length) {
    let kind = order.length % 3 !== 0;
    if (!left[kind].length) kind = !kind;
    const prev = order.length ? order[order.length - 1][0] : null, from = left[kind];
    let best = 0, top = -Infinity;
    if (prev != null) from.forEach((i, n) => {
      const alike = space.dim ? dot(space.matrix, space.dim, i, space.matrix.subarray(prev * space.dim, (prev + 1) * space.dim)) : -n / 100;
      const s = alike - (artistAt(space, i) === artistAt(space, prev) ? 10 : 0);
      if (s > top) { top = s; best = n; }
    });
    order.push([from.splice(best, 1)[0], kind]);
  }
  return order;
}

/** What to call a group: the genre that sets it apart, not the one half the library has.
 *  With no genre left to use, its biggest artist. */
function titleOf(space, group, common, titles) {
  const share = new Map();
  for (const r of group) for (const g of space.meta.genres[r.i] || []) {
    const name = genreName(g);
    if (name) share.set(name, (share.get(name) || 0) + r.w);
  }
  const total = weightOf(group);
  const names = [...share].filter(([, w]) => w >= NAMING_SHARE * total)
    .map(([name, w]) => [name, w * Math.log(1 + space.n / (common.get(name) || 1))])
    .sort((a, b) => b[1] - a[1]).map(([name]) => name);
  const title = [...names, ...topBy(group, (r) => space.meta.artist[r.i])].find((t) => !titles.has(t.toLowerCase()));
  if (!title) return null;
  titles.add(title.toLowerCase());
  return `${title} mix`;
}

/** Today's mixes for one listener, as rows to store: [{ title, subtitle, basis, tracks: [[id, fresh]] }]. */
function makeMixes(space, taste, { userId, day, now = Date.now() }) {
  const known = listenedTo(space, taste);
  const placed = space.dim ? known.filter((r) => space.origin[r.i] !== ORIGIN.NONE) : [];
  const basis = placed.length >= MIN_TRACKS ? 'sound' : 'genre';
  const rows = basis === 'sound' ? placed : known;
  if (rows.length < MIN_TRACKS || new Set(rows.map((r) => artistAt(space, r.i))).size < MIN_ARTISTS) return [];

  const total = weightOf(rows);
  const groups = (basis === 'sound' ? groupBySound(space, rows) : groupByGenre(space, rows))
    .filter((g) => weightOf(g) >= MIN_SHARE * total && g.length >= MIN_GROUP)
    .sort((a, b) => weightOf(b) - weightOf(a))
    .slice(0, MAX_MIXES);

  const used = new Set(), out = [], titles = new Set(), common = new Map();
  for (const gs of space.meta.genres) for (const g of new Set(gs.map(genreName))) common.set(g, (common.get(g) || 0) + 1);
  for (const [n, group] of groups.entries()) {
    const tracks = buildMix(space, taste, group, { basis, random: rng(`${userId}:${day}:${n}`), used, now });
    if (tracks.length < 10) continue;
    out.push({
      title: titleOf(space, group, common, titles) || `Daily mix ${out.length + 1}`,
      subtitle: topBy(group, (r) => space.meta.artist[r.i]).slice(0, 3).join(', '),
      basis,
      tracks: tracks.map(([i, fresh]) => [space.ids[i], fresh]),
    });
  }
  return out;
}

const MIXES_DDL = `
  CREATE TABLE IF NOT EXISTS daily_mixes (
    user_id INTEGER PRIMARY KEY,   -- one row each: a new day replaces the last
    day     TEXT NOT NULL,
    basis   TEXT NOT NULL,         -- 'sound' | 'genre': built again the day sound arrives
    mixes   TEXT NOT NULL
  );
`;

/** Today's mixes, built on the first read of the listener's day and the same until the next.
 *  Kept in the database so a restart does not change them mid-day. */
function dailyMixes(db, space, taste, { userId, day }) {
  if (userId == null) return [];
  const can = space.dim ? 'sound' : 'genre';
  const row = db.prepare('SELECT day, basis, mixes FROM daily_mixes WHERE user_id = ?').get(userId);
  let mixes = row && row.day === day && row.basis === can ? JSON.parse(row.mixes) : null;
  if (!mixes) {
    mixes = makeMixes(space, taste, { userId, day });
    // Nothing yet is not today's answer: ask again next time, there may be enough by then.
    if (mixes.length) {
      db.prepare('INSERT OR REPLACE INTO daily_mixes (user_id, day, basis, mixes) VALUES (?, ?, ?, ?)').run(userId, day, can, JSON.stringify(mixes));
    }
  }
  return mixes.map((m, n) => {
    // A track removed from the library since this morning is simply not in the mix.
    const tracks = m.tracks.map(([id, fresh]) => [space.index.get(id), fresh]).filter(([i]) => i != null)
      .map(([i, fresh]) => present(space, i, { fresh }));
    const secs = tracks.reduce((s, t) => s + (t.duration || 0), 0);
    return {
      id: `${day}:${n + 1}`, title: m.title, subtitle: m.subtitle, basis: m.basis, length: tracks.length,
      fresh: tracks.filter((t) => t.fresh).length,
      meta: `${tracks.length} tracks · ${span(secs)}`, tracks,
    };
  }).filter((m) => m.tracks.length);
}

module.exports = { dailyMixes, makeMixes, rng, MIXES_DDL, MAX_MIXES, MIX_LENGTH };
