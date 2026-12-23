'use strict';
// rank.js — how well a song fits what someone listens to. One score, shared by the daily
// mixes, stations and the time-of-day rail (ALGORITHMS.md §12 has the measurements).
//
//   fit = sound   like the ARTISTS listened to: an average over all of them, so one odd song
//                 does not steer it, leaning a little to the closest
//       − crowd   half of how close the artist sits to its nearest neighbours: some artists
//                 are near everything, and being near everything recommends nothing
//       + era     from the same years as what is listened to
//       + depth   how much of the artist the library holds: collected on purpose
//       + own     how far this song is toward that sound from the artist's usual
//
// Genre tags are left out on purpose: measured, they added nothing to the four above.
const { ORIGIN } = require('./space');

const WEIGHTS = { crowd: 0.5, era: 0.3, depth: 0.06, own: 0.5 };
const ERA_YEARS = 8;
/** What an unknown year is worth: about the average between two random artists. */
const ERA_UNKNOWN = 0.25;
/** An artist's neighbourhood is this share of all artists. */
const CROWD_SHARE = 0.02;
const MIN_SECONDS = 75;
/** Not an artist, so no "collected on purpose" and no sound of its own to speak of. */
const NOBODY = /^(|various( artists)?|va|unknown( artist)?|\[unknown\])$/;

/** Shorter than this is a skit, an intro or studio talk. */
const isSong = (space, i) => !(space.meta.duration[i] > 0 && space.meta.duration[i] < MIN_SECONDS);

function unit(v) {
  let n = 0;
  for (let d = 0; d < v.length; d++) n += v[d] * v[d];
  n = Math.sqrt(n);
  if (n > 0) for (let d = 0; d < v.length; d++) v[d] /= n;
  return v;
}

const profiles = new WeakMap();

/** What the score needs to know about each artist, once per built space. */
function profile(space) {
  const had = profiles.get(space);
  if (had) return had;
  const { n, dim, matrix, origin, meta } = space;
  const names = new Map(), of = new Int32Array(n);
  for (let i = 0; i < n; i++) {
    const name = (meta.artist[i] || '').toLowerCase().trim();
    if (!names.has(name)) names.set(name, names.size);
    of[i] = names.get(name);
  }
  const count = names.size;
  const centre = new Float32Array(count * dim), placed = new Uint8Array(count);
  const depth = new Float32Array(count), years = Array.from({ length: count }, () => []);
  for (let i = 0; i < n; i++) {
    const a = of[i];
    if (meta.year[i] > 0) years[a].push(meta.year[i]);
    if (!isSong(space, i)) continue;
    depth[a]++;
    if (!dim || origin[i] === ORIGIN.NONE) continue;
    placed[a] = 1;
    for (let d = 0, x = i * dim, y = a * dim; d < dim; d++) centre[y + d] += matrix[x + d];
  }
  const year = new Float32Array(count);
  for (let a = 0; a < count; a++) {
    if (placed[a]) unit(centre.subarray(a * dim, (a + 1) * dim));
    if (years[a].length) year[a] = years[a].sort((p, q) => p - q)[years[a].length >> 1];
    depth[a] = Math.log1p(depth[a]);
  }
  for (const [name, a] of names) if (NOBODY.test(name)) depth[a] = 0;

  const crowd = new Float32Array(count);
  const rows = [...placed.keys()].filter((a) => placed[a]);
  const k = Math.min(rows.length - 1, Math.max(1, Math.round(rows.length * CROWD_SHARE)));
  if (k >= 1) {
    const sims = rows.map(() => new Float32Array(rows.length));
    for (let x = 0; x < rows.length; x++) {
      const p = rows[x] * dim;
      sims[x][x] = -Infinity;
      for (let y = x + 1; y < rows.length; y++) {
        const q = rows[y] * dim;
        let s = 0;
        for (let d = 0; d < dim; d++) s += centre[p + d] * centre[q + d];
        sims[x][y] = sims[y][x] = s;
      }
      sims[x].sort();   // complete: every y < x was filled by its own turn
      let sum = 0;
      for (let j = 1; j <= k; j++) sum += sims[x][rows.length - j];
      crowd[rows[x]] = sum / k;
    }
  }
  const made = { of, count, centre, placed, depth, year, crowd };
  profiles.set(space, made);
  return made;
}

/** Weighted rows as interests, one per artist: that artist's sound IN THESE ROWS. Weights are
 *  compressed, so a favourite leads without being the only voice. */
function interestsOf(space, rows) {
  const p = profile(space), by = new Map();
  for (const { i, w } of rows) {
    if (!space.dim || space.origin[i] === ORIGIN.NONE) continue;
    const a = p.of[i];
    let t = by.get(a);
    if (!t) by.set(a, t = { vec: new Float32Array(space.dim), w: 0, year: p.year[a] });
    t.w += w;
    for (let d = 0, x = i * space.dim; d < space.dim; d++) t.vec[d] += w * space.matrix[x + d];
  }
  const out = [...by.values()];
  let total = 0;
  for (const t of out) { unit(t.vec); t.w = Math.log1p(t.w); total += t.w; }
  for (const t of out) t.w /= total || 1;
  return out;
}

/** The score, as a function of the row. Null when there is nothing to compare with. In
 *  centred-cosine units, so about one stranger-spread separates a good fit from a stranger. */
function fitTo(space, interests) {
  if (!interests.length) return null;
  const p = profile(space), { dim, matrix, origin } = space;
  const middle = new Float32Array(dim);
  for (const t of interests) for (let d = 0; d < dim; d++) middle[d] += t.w * t.vec[d];
  const artist = new Float32Array(p.count).fill(NaN), usual = new Float32Array(p.count);
  const ofArtist = (a) => {
    let near = 0, era = 0, at = 0;
    for (const t of interests) {
      let s = 0;
      for (let d = 0, y = a * dim; d < dim; d++) s += p.centre[y + d] * t.vec[d];
      near += t.w * Math.exp(s);
      at += t.w * s;
      era += t.w * (p.year[a] && t.year ? Math.exp(-Math.abs(p.year[a] - t.year) / ERA_YEARS) : ERA_UNKNOWN);
    }
    usual[a] = at;
    artist[a] = Math.log(near) - WEIGHTS.crowd * p.crowd[a] + WEIGHTS.era * era + WEIGHTS.depth * p.depth[a];
  };
  return (i) => {
    if (origin[i] === ORIGIN.NONE) return null;
    const a = p.of[i];
    if (Number.isNaN(artist[a])) ofArtist(a);
    let s = 0;
    for (let d = 0, x = i * dim; d < dim; d++) s += matrix[x + d] * middle[d];
    return artist[a] + WEIGHTS.own * (s - usual[a]);
  };
}

module.exports = { profile, interestsOf, fitTo, isSong, unit, WEIGHTS };
