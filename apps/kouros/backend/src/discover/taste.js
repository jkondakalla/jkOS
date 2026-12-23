'use strict';
// taste.js — what one listener likes, from what they did: plays, skips, picks and ratings.
//
// Everything decays, because taste moves: a skip from this week says more than one from June.
// Read fresh on each request and never stored, so deleting your signals really does take
// their influence away.

const { ORIGIN } = require('./space');

const DAY = 864e5;
const WINDOW_DAYS = 365;
/** A skip inside this long is "not this"; later than that, "not now". */
const EARLY_MS = 30_000;
/** At or below this, a station or a mix leaves the track out: about two recent early skips. */
const AVOID = -2;
/** Two songs start to sound alike here, in stranger units (queries.js); one unit on, they do. */
const CLOSE = 2;
const MAX_DISLIKES = 40;

const clamp = (x, lo, hi) => Math.max(lo, Math.min(hi, x));
const add = (m, k, v) => m.set(k, (m.get(k) || 0) + v);

/**
 * @returns {{ track: Map<number, number>, artist: Map<string, number>,
 *             plays: Map<number, { weight: number, last: number, count: number }> }}
 *   `track`/`artist`: liking, about -3..3 and -1..1. `plays`: how much, and how lately, each
 *   track was really listened to.
 */
function tasteOf(db, userId, { now = Date.now() } = {}) {
  const track = new Map(), artist = new Map(), plays = new Map();
  if (userId == null) return { track, artist, plays };
  const since = new Date(now - WINDOW_DAYS * DAY).toISOString();
  const age = (at, half) => Math.pow(0.5, Math.max(0, now - Date.parse(at)) / (half * DAY));

  for (const h of db.prepare(`SELECT CAST(h.item_ref AS INTEGER) AS id, h.started_at AS at, h.ms_played AS ms, h.completed, t.duration
                                FROM history h JOIN tracks t ON t.id = CAST(h.item_ref AS INTEGER)
                               WHERE h.user_id = ? AND h.started_at > ?`).all(userId, since)) {
    // One listen can be several rows (a pause, a locked phone); each counts for its share.
    const share = h.completed && !h.ms ? 1 : clamp((h.ms || 0) / Math.max(30_000, (h.duration || 180) * 1000), 0, 1);
    if (share < 0.1) continue;
    const p = plays.get(h.id) || { weight: 0, last: 0, count: 0 };
    p.weight += share * age(h.at, 60);
    p.last = Math.max(p.last, Date.parse(h.at));
    p.count += share;
    plays.set(h.id, p);
    add(track, h.id, 0.3 * share * age(h.at, 60));
  }

  const POINTS = { finish: 0.2, picked: 0.4 };
  for (const s of db.prepare(`SELECT item_ref AS id, at, kind, value FROM signals
                               WHERE user_id = ? AND at > ? AND item_ref IS NOT NULL AND kind IN ('skip', 'finish', 'picked')`).all(userId, since)) {
    const pts = s.kind === 'skip' ? ((s.value ?? 0) < EARLY_MS ? -1.2 : -0.5) : POINTS[s.kind];
    add(track, s.id, pts * age(s.at, 45));
  }
  // A rating is a statement, not a habit: it does not fade.
  for (const r of db.prepare('SELECT CAST(track_ref AS INTEGER) AS id, rating FROM ratings WHERE user_id = ?').all(userId)) {
    add(track, r.id, clamp(r.rating - 3, -3, 2) * 1.2);
  }

  const seen = new Map();
  const nameOf = db.prepare('SELECT artist FROM tracks WHERE id = ?').pluck();
  for (const [id, v] of track) {
    const liking = clamp(v, -3, 3);
    track.set(id, liking);
    const name = (nameOf.get(id) || '').toLowerCase();
    if (!name) continue;
    add(artist, name, liking);
    add(seen, name, 1);
  }
  // Shrunk toward 0: one skipped song is not an opinion about a band.
  for (const [name, sum] of artist) artist.set(name, clamp(sum / (seen.get(name) + 3), -1, 1));
  return { track, artist, plays };
}

/** What taste adds to a score, as a function of the row. `unit` is the size of one meaningful
 *  step on that score's own scale. Null: leave the row out. */
function leaning(space, taste, unit) {
  if (!taste || (!taste.track.size && !taste.artist.size)) return () => 0;
  return (i) => {
    const t = taste.track.get(space.ids[i]) || 0;
    if (t <= AVOID) return null;
    return unit * (0.25 * t + 0.4 * (taste.artist.get((space.meta.artist[i] || '').toLowerCase()) || 0));
  };
}

/** How much a row sounds like something this listener turned away, 0..1. A skip says "not
 *  this" about one song; three songs of one sound say it about the sound, whoever plays it.
 *  Only a close match counts, and the nearest one, so dislikes do not add up to a genre ban. */
function dislikes(space, taste) {
  if (!taste || !space.dim) return () => 0;
  const { dim, matrix, origin, calibration } = space;
  const bad = [...taste.track].filter(([, v]) => v <= -1).sort((a, b) => a[1] - b[1]).slice(0, MAX_DISLIKES)
    .map(([id, v]) => [space.index.get(id), -v / 3]).filter(([i]) => i != null && origin[i] !== ORIGIN.NONE);
  if (!bad.length) return () => 0;
  const spread = calibration ? calibration.strangerSpread : 0.3, zero = calibration ? calibration.strangerMean : 0;
  return (i) => {
    if (origin[i] === ORIGIN.NONE) return 0;
    let worst = 0;
    for (const [j, weight] of bad) {
      let s = 0;
      for (let d = 0, x = i * dim, y = j * dim; d < dim; d++) s += matrix[x + d] * matrix[y + d];
      worst = Math.max(worst, weight * clamp((s - zero) / spread - CLOSE, 0, 1));
    }
    return worst;
  };
}

module.exports = { tasteOf, leaning, dislikes, AVOID, EARLY_MS };
