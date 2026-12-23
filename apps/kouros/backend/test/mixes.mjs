// mixes.mjs — the taste model and the daily mixes, over a made-up library. No server.
//
// Four sounds (four directions in an 8-d space), 40 artists, 3 albums each. One listener plays
// a single album over and over and a little of three other sounds.
//
// Asserts: a group per sound, the repeated album not crowding out the others · no song twice,
// at most two per artist and one per album · mostly music not played lately · a skipped-away
// song left out · the same day answers the same, the next day does not · too little history
// answers nothing · without embeddings the groups come from genres and say so · the score
// (rank.js): era, depth, crowding, and "Various Artists" is nobody · a sound skipped away sinks
// whoever plays it · French store tags name mixes in English · the time-of-day rail is the
// listener's own, holds for the day, and learns from what they play at that hour.
//
//   node apps/kouros/backend/test/mixes.mjs
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const Database = require('better-sqlite3');
const { HISTORY, RATINGS } = require('../discovery.js');
const { DDL } = require('../src/signals/store.js');
const { buildSpace } = require('../src/discover/space.js');
const { tasteOf } = require('../src/discover/taste.js');
const { makeMixes, dailyMixes, MIXES_DDL } = require('../src/discover/mixes.js');
const { radio } = require('../src/discover/queries.js');
const { interestsOf, fitTo } = require('../src/discover/rank.js');
const { timeOfDay } = require('../src/discover/home.js');
const { longestStreak } = require('../src/discover/recap.js');

let pass = 0, fail = 0;
const ok = (cond, msg) => { if (cond) pass++; else { fail++; console.error('  ✗ ' + msg); } };

const SOUNDS = ['Punk', 'Rap', 'Piano', 'Dub'];
const db = new Database(':memory:');
db.exec(`CREATE TABLE tracks (id INTEGER PRIMARY KEY, path TEXT, title TEXT, artist TEXT, album TEXT, albumartist TEXT,
         year INTEGER, genres TEXT, duration REAL, cover_path TEXT)`);
db.exec(HISTORY.ddl() + RATINGS.ddl() + DDL + MIXES_DDL);
const rows = [];
let id = 0;
SOUNDS.forEach((g, s) => {
  for (let a = 0; a < 10; a++) for (let al = 0; al < 3; al++) for (let t = 0; t < 6; t++) {
    const r = { id: ++id, sound: s, artist: `${g} ${a}`, album: `${g} ${a} LP${al}`, title: `${g} ${a}.${al}.${t}`, duration: 200 };
    rows.push(r);
    db.prepare('INSERT INTO tracks VALUES (?,?,?,?,?,?,2000,?,?,NULL)').run(r.id, `/m/${r.id}.flac`, r.title, r.artist, r.album, r.artist, JSON.stringify([g]), r.duration);
  }
});
const none = { available: false };
const space = buildSpace({ db, vectorSpace: none, featureSpace: none, musicDir: '/m', libraryRootName: 'm' });
const genreOnly = { ...space };
// Four clean directions plus a little of each track's own.
const DIM = 8, matrix = new Float32Array(space.n * DIM), origin = new Uint8Array(space.n).fill(1);
for (let i = 0; i < space.n; i++) {
  const r = rows.find((x) => x.id === space.ids[i]);
  const v = new Array(DIM).fill(0); v[r.sound] = 1; v[4 + (r.id % 4)] = 0.25 + (r.id % 7) / 50;
  const n = Math.hypot(...v);
  v.forEach((x, d) => { matrix[i * DIM + d] = x / n; });
}
Object.assign(space, { matrix, dim: DIM, origin, calibration: { strangerMean: 0, strangerSpread: 0.25 } });

const now = Date.now();
const play = (user, r, times, daysAgo = 5) => {
  for (let k = 0; k < times; k++) {
    db.prepare('INSERT INTO history (user_id, item_ref, started_at, ms_played, completed) VALUES (?,?,?,?,1)')
      .run(user, String(r.id), new Date(now - (daysAgo + k * 0.3) * 864e5).toISOString(), r.duration * 1000);
  }
};
const of = (s) => rows.filter((r) => r.sound === s);
of(0).filter((r) => r.album === 'Punk 0 LP0').forEach((r) => play(1, r, 40));        // one album, on repeat
[1, 2, 3].forEach((s) => of(s).filter((r) => r.title.endsWith('.0.0')).slice(0, 6).forEach((r) => play(1, r, 1)));

const byId = new Map(rows.map((r) => [r.id, r]));
const make = (day, sp = space, user = 1) => makeMixes(sp, tasteOf(db, user), { userId: user, day, now });
const mixes = make('2026-12-22');

const soundsIn = mixes.map((m) => new Set(m.tracks.map(([t]) => byId.get(t).sound)));
ok(mixes.length === 4, `one mix per sound (got ${mixes.length}: ${mixes.map((m) => m.title)})`);
ok(soundsIn.every((s) => s.size === 1) && new Set(soundsIn.map((s) => [...s][0])).size === 4,
  `the groups cover every sound listened to, an album on repeat included (got ${soundsIn.map((s) => [...s])})`);
const flat = mixes.flatMap((m) => m.tracks.map(([t]) => t));
ok(new Set(flat).size === flat.length, 'no song is in two places');
const most = (m, k) => Math.max(...Object.values(m.tracks.reduce((o, [t]) => { const v = byId.get(t)[k]; o[v] = (o[v] || 0) + 1; return o; }, {})));
ok(mixes.every((m) => most(m, 'artist') <= 2 && most(m, 'album') === 1), 'at most two songs per artist and one per album');
ok(mixes.every((m) => m.tracks.filter(([, fresh]) => fresh).length >= m.tracks.length / 2), 'at least half of every mix is music not played lately');
ok(mixes.every((m) => m.basis === 'sound') && mixes.every((m) => /mix$/.test(m.title)), `mixes are named and say their basis (got ${mixes.map((m) => m.title)})`);

ok(JSON.stringify(make('2026-12-22')) === JSON.stringify(mixes), 'the same day answers the same mixes');
const tomorrow = new Set(make('2026-12-23').flatMap((m) => m.tracks.map(([t]) => t)));
ok(flat.filter((t) => tomorrow.has(t)).length < flat.length * 0.8, 'the next day is another set');

// Stored: a read later in the day is the same even after more listening.
const first = dailyMixes(db, space, tasteOf(db, 1), { userId: 1, day: '2026-12-22' });
play(1, of(1)[30], 30, 0);
ok(JSON.stringify(dailyMixes(db, space, tasteOf(db, 1), { userId: 1, day: '2026-12-22' })) === JSON.stringify(first), "a day's mixes hold for the day");

// Skips.
const seed = of(2)[0].id;
const target = radio(space, [seed], { k: 40, taste: tasteOf(db, 1) }).results[0].id;
for (let k = 0; k < 3; k++) db.prepare("INSERT INTO signals (user_id, kind, item_ref, value) VALUES (1, 'skip', ?, 4000)").run(target);
const after = radio(space, [seed], { k: 40, taste: tasteOf(db, 1) }).results;
ok(!after.some((t) => t.id === target), 'a song skipped early three times leaves the station');
ok(radio(space, [seed], { k: 40, taste: tasteOf(db, 2) }).results.some((t) => t.id === target), "…for them; another listener's station is untouched");
ok(!make('2026-12-24').some((m) => m.tracks.some(([t]) => t === target)), '…and the mixes');
db.prepare('DELETE FROM signals WHERE user_id = 1').run();
ok(radio(space, [seed], { k: 40, taste: tasteOf(db, 1) }).results[0].id === target, 'deleting the signals takes their influence away');

ok(make('2026-12-22', space, 9).length === 0, 'no history: no mixes');
of(0).slice(0, 5).forEach((r) => play(3, r, 9));
ok(make('2026-12-22', space, 3).length === 0, 'one artist and five songs: no mixes yet, rather than bad ones');
const g = make('2026-12-22', { ...genreOnly, dim: 0 });
ok(g.length === 4 && g.every((m) => m.basis === 'genre'), `no embeddings: groups by genre, and says so (got ${g.map((m) => `${m.title}/${m.basis}`)})`);

// The order: no artist twice in a row while there is another to play.
ok(mixes.every((m) => m.tracks.every(([t], n) => !n || byId.get(t).artist !== byId.get(m.tracks[n - 1][0]).artist)), 'no artist plays twice in a row');

// The score, over hand-placed artists. Each is [name, sound, year, songs]; the listener plays "Me".
const small = (artists) => {
  const list = artists.flatMap(([artist, v, year, songs]) => Array.from({ length: songs }, () => ({ artist, v, year })));
  const dim = artists[0][1].length, m = new Float32Array(list.length * dim);
  list.forEach(({ v }, i) => v.forEach((x, d) => { m[i * dim + d] = x / Math.hypot(...v); }));
  return { n: list.length, dim, matrix: m, origin: new Uint8Array(list.length).fill(1), calibration: null,
    meta: { artist: list.map((r) => r.artist), year: Int16Array.from(list, (r) => r.year), duration: new Float32Array(list.length).fill(200) } };
};
const fitOf = (sp) => { const f = fitTo(sp, interestsOf(sp, [{ i: 0, w: 1 }])); return (name) => f(sp.meta.artist.indexOf(name)); };
{
  const f = fitOf(small([['Me', [1, 0, 0], 1994, 3], ['Same years', [1, 1, 0], 1995, 3], ['Later', [1, 1, 0], 2021, 3], ['No year', [1, 1, 0], 0, 3],
    ['Collected', [1, 1, 0], 2021, 40], ['Various Artists', [1, 1, 0], 2021, 40]]));
  ok(f('Same years') > f('No year') && f('No year') > f('Later'), 'the same sound from the same years fits better, and an unknown year sits between');
  ok(f('Collected') > f('Later'), 'an artist the library holds a lot of fits better');
  ok(f('Various Artists') <= f('Later'), '…but "Various Artists" is not someone you collect');
}
{
  // Two artists equally close to "Me"; one of them sits in a crowd.
  const f = fitOf(small([['Me', [1, 0, 0], 2000, 3], ['Own', [1, 0, 1], 2000, 3], ['Crowded', [1, 1, 0], 2000, 3], ['Twin', [1, 1.05, 0], 2000, 3]]));
  ok(f('Own') > f('Crowded') + 0.05, `of two equally close, the one not close to everything wins (got ${f('Own')} / ${f('Crowded')})`);
}

// A sound turned away: three skipped songs of one artist sink another artist's songs that sound
// the same, below songs a little further from the seed.
{
  const sp = small([['Seed', [1, 0, 0], 2000, 1], ['Skipped', [1, 0.8, 0], 2000, 3], ['Alike', [1, 0.78, 0], 2000, 3], ['Other', [1, 0, 0.9], 2000, 3]]);
  Object.assign(sp, { ids: Int32Array.from({ length: sp.n }, (_, i) => i), index: new Map(Array.from({ length: sp.n }, (_, i) => [i, i])), calibration: { strangerMean: 0, strangerSpread: 0.25 } });
  Object.assign(sp.meta, { title: sp.meta.artist.map((_, i) => `t${i}`), album: [], albumKey: sp.meta.artist.map((_, i) => `a${i}`), genres: sp.meta.artist.map(() => []), cover: [] });
  const first = (track) => radio(sp, [0], { k: 4, taste: { track: new Map(track), artist: new Map(), plays: new Map() } }).results.find((t) => t.artist !== 'Skipped').artist;
  ok(first([]) === 'Alike' && first([[1, -1.5], [2, -1.5], [3, -1.5]]) === 'Other', `skipping a sound sinks it for other artists too (got ${first([])} → ${first([[1, -1.5], [2, -1.5], [3, -1.5]])})`);
}

// Names: the shop's French tags in English, and the genre that sets a group apart.
{
  const tags = [['Rock', 'Punk - New Wave'], ['Rock', 'Alternatif et Indé'], ['Rock', 'Classique'], ['Rock', 'Divers']];
  const named = { ...space, meta: { ...space.meta, genres: [...space.ids].map((t) => tags[byId.get(t).sound]) } };
  const titles = make('2026-12-22', named).map((m) => m.title).sort();
  ok(JSON.stringify(titles) === JSON.stringify(['Alternative mix', 'Classical mix', 'Punk mix', 'Rock mix']), `mixes are named by what sets them apart, in English (got ${titles})`);
}

// Time of day. Features: energy and the rest follow the sound, so Punk is loud and Piano quiet.
{
  const level = [0.95, 0.6, 0.45, 0.5], feat = { ...space, features: new Float32Array(space.n * 6) };
  for (let i = 0; i < space.n; i++) feat.features.fill(level[byId.get(space.ids[i]).sound], i * 6, i * 6 + 6);
  const rail = (user, extra = {}) => timeOfDay(feat, { hour: 9, k: 12, taste: tasteOf(db, user), userId: user, day: '2026-12-22', ...extra }).results.map((t) => t.id);
  of(1).filter((r) => r.title.endsWith('.0.1')).slice(0, 6).forEach((r) => play(5, r, 2));
  const share = (list, s) => list.filter((t) => byId.get(t).sound === s).length / list.length;
  ok(share(rail(5), 1) > share(rail(9), 1) + 0.3, `the rail leans to the listener's own music (Rap ${share(rail(5), 1)} against ${share(rail(9), 1)})`);
  ok(String(rail(5)) === String(rail(5)) && String(rail(5)) !== String(rail(5, { day: '2026-12-23' })), 'it holds for the day and changes the next');
  const mornings = (hour) => Array.from({ length: 60 }, (_, n) => ({ item_ref: String(of(0)[n].id), started_at: `2026-12-20T${hour}:00:00Z`, completed: 1 }));
  ok(share(rail(9, { history: mornings('09') }), 0) > 0.5 && share(rail(9, { history: mornings('20') }), 0) === 0 && share(rail(9), 0) === 0,
    'loud mornings make a loud morning rail; loud evenings do not');
}

ok(longestStreak(['2026-02-27', '2026-02-28', '2026-03-01', '2026-03-05']) === 3 && longestStreak([]) === 0, 'a streak crosses a month end');

console.log(`\nmixes: ${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);
