'use strict';
// routes/discover.js — the HTTP surface over src/discover (the similarity engine).
//
// Every response carries the BASIS of its answer ('embedding' | 'metadata' |
// 'none') and, where relevant, the per-row origin ('measured' | 'inferred'). That
// is not decoration: the embedder backfills over hours, so at any moment part of
// the library has a real vector, part inherits its album's, and part has nothing
// at all. A UI that cannot tell those apart will present a genre guess as an
// acoustic match, and the first time that is obvious to the listener the whole
// feature stops being trusted. Cheaper to be honest on the wire.
const { Router } = require('express');
const { callerDay, callerZone, zonedParts } = require('@jkos/weave/server');

function ids(param) {
  return String(param || '')
    .split(',')
    .map((s) => Number.parseInt(s, 10))
    .filter(Number.isFinite);
}

function clamp(v, dflt, min, max) {
  const n = Number.parseInt(v, 10);
  if (!Number.isFinite(n)) return dflt;
  return Math.max(min, Math.min(n, max));
}

function num(v, dflt) {
  const n = Number.parseFloat(v);
  return Number.isFinite(n) ? n : dflt;
}

/**
 * @param {{ discovery: ReturnType<typeof import('../discover').createDiscovery>,
 *           db: import('better-sqlite3').Database }} deps
 */
function createDiscoverRouter({ discovery, db }) {
  const router = Router();
  const home = require('../discover/home');
  const recent = require('../discover/recent');
  const { tasteOf } = require('../discover/taste');
  const { dailyMixes } = require('../discover/mixes');
  const { recap } = require('../discover/recap');

  /** What this listener likes. A station without it is still a station. */
  function tasteFor(req) {
    try { return tasteOf(db, req.user?.sub ?? null); }
    catch (err) { console.warn(`[kouros discover] taste read failed: ${err.message}`); return tasteOf(db, null); }
  }

  /** This user's play history, newest first — the input to every personalised
   *  rail. Read directly rather than over the collection route: this is the same
   *  process, and a self-HTTP call to read one's own table is a round trip for
   *  nothing. Owner-scoped exactly as the collection would. */
  function historyFor(req, limit = 400) {
    const sub = req.user && req.user.sub;
    if (sub == null) return [];
    try {
      return db.prepare(
        'SELECT item_ref, started_at, ms_played, completed, updated_at FROM history WHERE user_id = ? ORDER BY id DESC LIMIT ?'
      ).all(sub, limit);
    } catch (err) {
      console.warn(`[kouros discover] history read failed: ${err.message}`);
      return [];
    }
  }

  /* Coverage — what the embedder has actually reached. The vibe map and every
     "why is this rail empty" question in the UI reads this. */
  router.get('/api/discover/stats', (_req, res) => {
    try {
      res.json(discovery.stats());
    } catch (err) {
      console.error(`[kouros] discover stats failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to read discovery stats' });
    }
  });

  /* One track's pulsarmap — the mel matrix decimated to ~2 s rows and quantised
     to one byte, revealed as the track plays (ALGORITHMS.md §9).

     ⚠️ **JSON, NOT A BINARY ENDPOINT.** ~17 KB of uint8 is ~23 KB base64 in an
     ordinary body, and staying JSON keeps this read inside every contract the
     suite already enforces. A binary surface would sit outside all of them to
     save 6 KB.

     ⚠️ **404 IS RESERVED FOR A TRACK THAT DOES NOT EXIST.** A track with no mesh
     yet answers 200 with `state: 'pending'`, because that is the steady state
     during a fill and not an error — the same reason every other discovery
     surface degrades and says so rather than failing. */
  router.get('/api/discover/mesh/:id', (req, res) => {
    try {
      const id = Number.parseInt(req.params.id, 10);
      if (!Number.isFinite(id)) return res.status(400).json({ error: 'bad id' });
      const mesh = discovery.mesh(id);
      if (!mesh) return res.status(404).json({ error: 'No such track' });
      res.json(mesh);
    } catch (err) {
      console.error(`[kouros] mesh failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to read the pulsarmap' });
    }
  });

  /* More like this. */
  router.get('/api/discover/similar/:id', (req, res) => {
    try {
      const id = Number.parseInt(req.params.id, 10);
      if (!Number.isFinite(id)) return res.status(400).json({ error: 'bad id' });
      res.json(discovery.similar(id, { k: clamp(req.query.k, 24, 1, 100) }));
    } catch (err) {
      console.error(`[kouros] similar failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to find similar tracks' });
    }
  });

  /* An endless station around one or more seed tracks. */
  router.get('/api/discover/radio', (req, res) => {
    try {
      const seeds = ids(req.query.seed);
      if (!seeds.length) return res.status(400).json({ error: 'seed is required' });
      res.json(discovery.radio(seeds, { k: clamp(req.query.k, 60, 1, 200), taste: tasteFor(req) }));
    } catch (err) {
      console.error(`[kouros] radio failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to build radio' });
    }
  });

  /* One run — a sequenced set with an arc. */
  router.get('/api/discover/run', (req, res) => {
    try {
      const seedId = Number.parseInt(req.query.seed, 10);
      if (!Number.isFinite(seedId)) return res.status(400).json({ error: 'seed is required' });
      res.json(discovery.run({
        seedId,
        length: clamp(req.query.length, 14, 3, 60),
        arc: String(req.query.arc || 'rise'),
      }));
    } catch (err) {
      console.error(`[kouros] run failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to build run' });
    }
  });

  /* The vibe space: every covered track's place in the 3-D cloud and along the
     energy rail, packed; the labelled regions; what the rail and the colour mean.
     Cached in the service, and `available: false` with a reason when the index
     carries no verified basis. */
  router.get('/api/discover/map', (_req, res) => {
    try {
      res.json(discovery.map());
    } catch (err) {
      console.error(`[kouros] map failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to build vibe map' });
    }
  });

  /* What sits near a point in the vibe space. x/y/z are display units in the unit
     cube, [-1, 1]; w is the energy percentile, [0, 1]. All four are required: a
     point with no energy is a line through the cloud, not a place. */
  router.get('/api/discover/near', (req, res) => {
    try {
      const point = { x: num(req.query.x, NaN), y: num(req.query.y, NaN),
                      z: num(req.query.z, NaN), w: num(req.query.w, NaN) };
      if (!Object.values(point).every(Number.isFinite)) {
        return res.status(400).json({ error: 'x, y, z and w are required' });
      }
      res.json({ results: discovery.nearPoint(point, { k: clamp(req.query.k, 40, 1, 120) }) });
    } catch (err) {
      console.error(`[kouros] near failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to read the map' });
    }
  });

  /* The whole Home page in ONE request. Home is five rails; five round trips on a
     phone is five chances to paint half a screen. The rails are independent and
     all cheap once the space is built, so they are assembled together. */
  router.get('/api/discover/home', (req, res) => {
    try {
      const space = discovery.current();
      const history = historyFor(req);
      const taste = tasteFor(req);
      // "Morning" is a property of where the LISTENER is, not of where the process
      // runs. `?hour=` is the declared explicit override (see discovery.js); the
      // FALLBACK now comes from the caller's zone rather than from the container's
      // clock (D5 / XC-4). KourOS had reached the right conclusion here and then
      // invented its own answer to it — a per-app query param for a question the
      // whole suite asks — which is exactly the reinvention D5 exists to stop.
      const hour = clamp(req.query.hour, zonedParts(new Date(), callerZone(req)).hour, 0, 23);
      const st = space.stats;
      res.json({
        stats: st,
        // The page's two lines about the library, said here (a widget computes nothing).
        library_label: `${Number(st.tracks || 0).toLocaleString('en-US')} tracks in the library`,
        coverage_label: st.dim > 0
          ? `${Number(st.measured || 0).toLocaleString('en-US')} of ${Number(st.tracks || 0).toLocaleString('en-US')} tracks analysed`
            + (st.inferred > 0 ? ` · ${Number(st.inferred).toLocaleString('en-US')} matched by album` : '')
          : null,
        time_of_day: home.timeOfDay(space, { hour, k: clamp(req.query.k, 18, 1, 60), taste, history,
          zone: callerZone(req), day: callerDay(req), userId: req.user?.sub }),
        // One per major group in what you listen to, new each day (discover/mixes.js).
        mixes: dailyMixes(db, space, taste, { userId: req.user?.sub, day: callerDay(req) }),
        runs: home.runs(space, history, { count: 3, length: 14 }),
        deep_in: home.deepIn(space, history, { k: 8 }),
        // Where you played FROM — albums, playlists, artists, stations, books — one
        // tile each, newest first (discover/recent.js). Replaced a per-TRACK rail
        // that had been empty for every listener since it shipped (home.js's
        // trackIndexOf).
        recent: recent.recentContexts(db, req.user && req.user.sub, { k: 14 }),
        // Unfinished audiobooks with a saved position — long-term resume is a book's.
        continue_books: recent.continueBooks(db, req.user && req.user.sub, { k: 12 }),
        fresh_albums: home.freshAlbums(db, space, { k: 18 }),
      });
    } catch (err) {
      console.error(`[kouros] home failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to build home' });
    }
  });

  /* Your year: how much, what, when, how wide. Your own history only. */
  router.get('/api/recap', (req, res) => {
    try {
      const thisYear = Number(callerDay(req).slice(0, 4));
      res.json(recap(db, req.user.sub, { year: clamp(req.query.year, thisYear, 2000, thisYear), zone: callerZone(req) }));
    } catch (err) {
      console.error(`[kouros] recap failed: ${err.message}`);
      res.status(500).json({ error: 'Failed to build your year' });
    }
  });

  return router;
}

module.exports = { createDiscoverRouter };
