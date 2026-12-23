// signals.smoke.mjs — what KourOS records about how someone listens, and every limit on it.
// Boots the real server with a real keypair; the rules the DATABASE holds are tried against
// the database directly, past every route.
//
//   · 401 without a token · a bad event refuses the batch · the server stamps the time
//   · owner scoping: list, export, erase and settings reach only the caller's rows
//   · the switch: off records nothing, through the API and through raw SQL; on again records
//   · append-only: raw UPDATE refused
//   · surfaces lose ids and query strings, so a total cannot carry a name or a search
//   · totals: admin only, and a group under three people shows no number; the kept daily
//     totals refuse such a group outright
//   · retention: a day past 13 months is totalled and its details deleted; a newer one stays
//   · erase leaves play history alone
//   · recap: the listener's own year, in their time zone
//
//   node apps/kouros/backend/test/signals.smoke.mjs
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';
import { smoke, forgeTokens } from '../../../../test/lib/smoke.mjs';

const require = createRequire(import.meta.url);
const Database = require('better-sqlite3');
const { createSignalStore, keptFrom, MIN_PEOPLE } = require('../src/signals/store.js');

const BACKEND = join(dirname(fileURLToPath(import.meta.url)), '..');
// Claimed in the suite-manifest port registry ('kouros:signals.smoke').
const PORT = 3996;
const { tmp, ok, boot, crashed, done } = smoke('signals.smoke');
const { publicKey, mkToken } = forgeTokens({ issuer: 'jkos-auth' });
const token = (sub, role = 'user') => mkToken({ sub, role, scope: ['kouros:write'] });
const A = token(801), B = token(802), C = token(803), ADMIN = token(899, 'admin');

async function req(method, path, body, tok, headers = {}) {
  const r = await fetch(`http://127.0.0.1:${PORT}${path}`, {
    method, headers: { 'Content-Type': 'application/json', ...(tok ? { Authorization: `Bearer ${tok}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, json: await r.json().catch(() => null), headers: r.headers };
}
const send = (tok, ...events) => req('POST', '/api/signals', { events }, tok);
const list = async (tok, q = '') => (await req('GET', `/api/signals${q}`, undefined, tok)).json;
const refused = (fn) => { try { fn(); return false; } catch { return true; } };

try {
  const MUSIC_DIR = join(tmp, 'music'); mkdirSync(MUSIC_DIR);
  const DB_PATH = join(tmp, 'test.db');
  await boot({ cwd: BACKEND, port: PORT, service: 'kouros', env: { DB_PATH, MUSIC_DIR, JKOS_AUTH_PUBLIC_KEY: publicKey, JKOS_AUTH_ISSUER: 'jkos-auth' } });
  const db = new Database(DB_PATH);

  ok((await req('GET', '/api/signals')).status === 401 && (await send(null, { kind: 'skip' })).status === 401, 'no token: 401');
  ok((await send(A, { kind: 'finish' }, { kind: 'spy' })).status === 400 && (await list(A)).length === 0, 'one bad event refuses the whole batch');
  ok((await req('POST', '/api/signals', { events: [] }, A)).status === 400, 'an empty batch is refused');

  const r = await send(A, { kind: 'skip', surface: 'mix', item_ref: 7, value: 4000, at: '1999-01-01T00:00:00.000Z' }, { kind: 'search', surface: 'search', value: 3, text: '  dua lipa ' });
  ok(r.status === 201 && r.json.recorded === 2 && r.json.recording === true, `recording is on by default (got ${JSON.stringify(r.json)})`);
  const mine = await list(A);
  ok(mine.length === 2 && mine[0].text === 'dua lipa' && mine[1].item_ref === 7, 'the caller reads their own signals back, newest first');
  ok(mine.every((s) => s.at > '2026'), 'the server stamps the time, whatever the client sends');
  ok((await list(A, '?kind=skip')).length === 1, 'the kind filter holds');

  // Isolation.
  await send(B, { kind: 'search', text: 'private to B' });
  ok((await list(A)).every((s) => s.text !== 'private to B') && (await list(B)).length === 1, "one person's signals never reach another");
  const exp = await req('GET', '/api/signals/export', undefined, A);
  ok(/attachment/.test(exp.headers.get('content-disposition')) && exp.json.signals.length === 2 && !JSON.stringify(exp.json).includes('private to B'),
    'the download is the caller\'s own, all of it');

  // The switch.
  ok((await req('GET', '/api/signals/settings', undefined, A)).json.noticed_at === null, 'the notice has not been answered yet');
  const off = await req('PATCH', '/api/signals/settings', { recording: false }, A);
  ok(off.json.recording === false && typeof off.json.noticed_at === 'string', 'turned off, and the notice counts as answered');
  const quiet = await send(A, { kind: 'skip', item_ref: 7 });
  ok(quiet.json.recorded === 0 && quiet.json.recording === false && (await list(A)).length === 2, 'off: nothing is recorded, and the client is told');
  db.prepare("INSERT INTO signals (user_id, kind) VALUES (801, 'skip')").run();
  ok((await list(A)).length === 2, 'off: the DATABASE refuses it too, whoever writes');
  ok((await send(B, { kind: 'skip' })).json.recorded === 1, "A's switch is A's only");
  ok((await req('PATCH', '/api/signals/settings', { recording: 'no' }, A)).status === 400, 'a switch is true or false');
  await req('PATCH', '/api/signals/settings', { recording: true }, A);
  ok((await send(A, { kind: 'finish' })).json.recorded === 1, 'on again: recorded again');

  ok(refused(() => db.prepare("UPDATE signals SET text = 'rewritten' WHERE user_id = 802").run()), 'a recorded signal cannot be rewritten');

  // Totals.
  await send(A, { kind: 'error', surface: '/api/albums/42?q=secret+band', value: 500 });
  ok((await list(A, '?kind=error'))[0].surface === '/api/albums/:id', 'a place loses its ids and its query');
  await send(A, { kind: 'error', surface: 'Secret Band — Demo', value: 500 });
  ok((await list(A, '?kind=error'))[0].surface === 'other', 'anything that is not a place is "other"');
  for (const t of [A, B, C]) await send(t, { kind: 'slow', surface: '/api/tracks', value: 5000 });
  ok((await req('GET', '/api/signals/totals', undefined, A)).status === 403, 'totals: refused to a user');
  const totals = (await req('GET', '/api/signals/totals', undefined, ADMIN)).json;
  const slow = totals.find((t) => t.kind === 'slow'), search = totals.find((t) => t.kind === 'search');
  ok(slow?.events === 3 && slow?.people === 3 && slow?.hidden === false, `three people: the total shows (got ${JSON.stringify(slow)})`);
  ok(search?.hidden === true && search?.events === null && search?.people === null, `fewer than three: it shows no number (got ${JSON.stringify(search)})`);
  ok(!/dua lipa|private to B|80[123]/.test(JSON.stringify(totals)), 'totals carry no search text and no user id');
  ok((await req('GET', '/api/signals/totals?month=yesterday', undefined, ADMIN)).status === 400, 'totals: a month is a month');
  ok(refused(() => db.prepare("INSERT INTO signal_days VALUES ('2025-01-01', 'skip', 'mix', 9, 2)").run()), 'the database refuses to keep a total over two people');

  // Retention, on the same database.
  const old = (user, at, kind) => db.prepare('INSERT INTO signals (user_id, at, kind, surface) VALUES (?, ?, ?, ?)').run(user, at, kind, 'mix');
  const edge = keptFrom();
  const before = new Date(Date.parse(edge) - 1000).toISOString(), day = before.slice(0, 10);
  for (const u of [801, 802, 803]) old(u, before, 'skip');
  old(801, before, 'finish');
  old(801, `${edge}T00:00:00.000Z`, 'stall');
  createSignalStore(db).sweepIfDue();
  const kept = db.prepare('SELECT kind, events, people FROM signal_days WHERE day = ?').all(day);
  ok(kept.length === 1 && kept[0].kind === 'skip' && kept[0].people === MIN_PEOPLE, `past 13 months: the total stays, a lone person's does not (got ${JSON.stringify(kept)})`);
  ok(db.prepare('SELECT COUNT(*) FROM signals WHERE at < ?').pluck().get(edge) === 0, 'past 13 months: every detail is gone');
  ok(db.prepare("SELECT COUNT(*) FROM signals WHERE kind = 'stall'").pluck().get() === 1, 'the first day inside 13 months stays');
  ok(keptFrom(new Date('2027-03-31T12:00:00Z')) === '2026-02-28', `13 months before 31 March is the end of February (got ${keptFrom(new Date('2027-03-31T12:00:00Z'))})`);

  // Recap, across a midnight: 04:30 UTC on 1 January is still 31 December in New York.
  const track = db.prepare("INSERT INTO tracks (path, title, artist, album, duration) VALUES ('/x/1.flac', 'Late', 'Night', 'Owls', 200)").run().lastInsertRowid;
  await req('POST', '/api/history', { item_ref: Number(track), started_at: '2026-01-01T04:30:00.000Z', ms_played: 200000, completed: true }, A);
  const ny = { 'X-JKOS-TZ': 'America/New_York' };
  const y25 = (await req('GET', '/api/recap?year=2025', undefined, A, ny)).json;
  ok(y25.days === 1 && y25.top_artists[0]?.title === 'Night' && y25.busiest_hour === 23, `recap: a year ends at THEIR midnight (got ${JSON.stringify([y25.days, y25.busiest_hour])})`);
  ok((await req('GET', '/api/recap?year=2026', undefined, A, ny)).json.empty === true, 'recap: …so it is not in the next year');
  ok((await req('GET', '/api/recap?year=2025', undefined, B, ny)).json.empty === true, "recap: another person's year is not yours");

  // Erase.
  const gone = await req('DELETE', '/api/signals', undefined, A);
  ok(gone.json.deleted > 0 && (await list(A)).length === 0, 'erase: every signal of the caller\'s is gone');
  ok((await list(B)).length > 0, "erase: nobody else's");
  ok((await req('GET', '/api/history', undefined, A)).json.length === 1, 'erase: play history stays');
  db.close();
} catch (e) { crashed(e); } finally { done(); }
