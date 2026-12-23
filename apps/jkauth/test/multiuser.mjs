// TEST-6 · Multi-user collision sim — the spec for ARCH-7.
//
//   node apps/jkauth/test/multiuser.mjs
//
// Boots a REAL jkAuth (in-process RSA keypair, throwaway DB) with two humans
// (admin A + regular user B), a guest, and a delegation-enrolled service client,
// then drives the multi-user concerns ARCH-7 introduced — the ones a single-user
// harness can't see:
//
//   · preference ISOLATION — A's prefs never leak into B's blob
//   · DEEP MERGE (ARCH-7.2) — patching one slice (theme.primary) preserves the
//     sibling slices (theme.mode/secondary, effects) a shallow spread would drop
//   · OPTIMISTIC LOCK (ARCH-7.2) — a stale-version write 409s CONFLICT, and the
//     re-apply-onto-fresh-blob retry preserves the concurrent slice
//   · ROLE-SCOPED WIDGETS (ARCH-7.1) — an admin-only published widget is invisible
//     to a user/guest; publish stays admin-only
//   · audit scoping + delegated-write attribution in auth_events
//   · UPGRADE — an older build's rows (the AI switch, registry paths) booted by this code
//
// Item isolation across users is BeigeBoard's concern and is covered by
// apps/beigeboard/backend/test/items.smoke.mjs (TEST-4); this file owns the jkAuth
// half of the multi-user contract.

import { execFileSync } from 'node:child_process';
import { generateKeyPairSync } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { mkdtempSync, rmSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { startServer, testPort } from '../../../test/lib/smoke.mjs';

const __dirname = dirname(fileURLToPath(import.meta.url));
const SERVER = join(__dirname, '..', 'server.js');

const { privateKey, publicKey } = generateKeyPairSync('rsa', {
  modulusLength: 2048,
  publicKeyEncoding: { type: 'spki', format: 'pem' },
  privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
});

let pass = 0, fail = 0;
const ok = (name, cond, extra = '') => { if (cond) { pass++; } else { fail++; console.error(`  ✗ ${name}  ${extra}`); } };

// ── Boot ─────────────────────────────────────────────────────────────────────
const tmp = mkdtempSync(join(tmpdir(), 'jkauth-multiuser-'));
// Band clear of the test-port registry (3980–3996) + discover spares (4083–4086).
const port = testPort(5500, 500);
const base = `http://127.0.0.1:${port}`;
const server = startServer({ port, service: 'jkauth', args: [SERVER], env: {
    DB_PATH: join(tmp, 'auth.db'),
    JKOS_AUTH_PRIVATE_KEY: privateKey,
    JKOS_AUTH_PUBLIC_KEY: publicKey,
    COOKIE_DOMAIN: 'localhost',
    AUTH_ORIGIN: base,
    PORTAL_URL: base,
    NODE_ENV: 'test',
    GUEST_PASSWORD: 'guestpass123',
    JKOS_SERVICE_CLIENTS: 'prober:probersecret:beigeboard:write',
    JKOS_DELEGATION_CLIENTS: 'prober',
    RL_CREDENTIALS: '1000', RL_REFRESH: '1000',
} });

// A per-client cookie jar so A / B / guest hold independent sessions.
function newJar() { return new Map(); }
function foldCookies(jar, res) {
  for (const c of res.headers.getSetCookie?.() ?? []) {
    const pair = c.split(';')[0];
    const i = pair.indexOf('=');
    const name = pair.slice(0, i).trim(), val = pair.slice(i + 1).trim();
    if (val === '') jar.delete(name); else jar.set(name, val);
  }
}
async function api(jar, method, path, { json } = {}) {
  const h = {};
  if (jar && jar.size) h.Cookie = [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
  let body;
  if (json !== undefined) { h['Content-Type'] = 'application/json'; body = JSON.stringify(json); }
  const res = await fetch(base + path, { method, headers: h, body, redirect: 'manual' });
  if (jar) foldCookies(jar, res);
  let data = null; try { data = await res.json(); } catch { /* non-JSON */ }
  return { status: res.status, json: data };
}
function done(code) {
  server.stop();
  try { rmSync(tmp, { recursive: true, force: true }); } catch { /* best effort */ }
  console.log(`\nmultiuser: ${pass} passed, ${fail} failed`);
  process.exit(code ?? (fail ? 1 : 0));
}

try {
  const up = await server.ready();
  if (!up.ok) { console.error(`jkAuth never became healthy — ${up.why}:\n` + server.log()); done(1); }

  const A = newJar(), B = newJar(), G = newJar();

  // ── 1. two humans (admin A, user B) + a guest ─────────────────────────────────
  const regA = await api(A, 'POST', '/auth/register', { json: { email: 'a@jkos.net', name: 'Alice', password: 'password123' } });
  ok('A registers → 201 admin (first non-guest)', regA.status === 201 && regA.json?.user?.role === 'admin', `${regA.status} ${JSON.stringify(regA.json?.user)}`);
  const aId = String(regA.json.user.id);
  // Registration is by invitation: the admin mints B's invite.
  const inviteB = (await api(A, 'POST', '/auth/invites', { json: {} })).json?.code;
  const regB = await api(B, 'POST', '/auth/register', { json: { email: 'b@jkos.net', name: 'Bob', password: 'password123', invite: inviteB } });
  ok('B registers → 201 user (second is not admin)', regB.status === 201 && regB.json?.user?.role === 'user', `${regB.status} ${JSON.stringify(regB.json?.user)}`);
  const bId = String(regB.json.user.id);
  const guest = await api(G, 'POST', '/auth/guest', { json: { password: 'guestpass123' } });
  ok('guest login → 200', guest.status === 200 && guest.json?.user?.role === 'guest', `${guest.status} ${JSON.stringify(guest.json)}`);

  // ── 2. preference isolation — A and B have independent blobs ───────────────────
  await api(A, 'PATCH', '/auth/profile', { json: { preferences: { theme: { mode: 'dark', primary: '#aa0000', secondary: '#00aa00' } } } });
  await api(B, 'PATCH', '/auth/profile', { json: { preferences: { theme: { mode: 'light', primary: '#0000bb', secondary: '#bb00bb' } } } });
  const profA = await api(A, 'GET', '/auth/profile');
  const profB = await api(B, 'GET', '/auth/profile');
  ok("A's prefs are A's", profA.json?.preferences?.theme?.primary === '#aa0000', JSON.stringify(profA.json?.preferences));
  ok("B's prefs are B's (no cross-user leak)", profB.json?.preferences?.theme?.primary === '#0000bb', JSON.stringify(profB.json?.preferences));
  ok('GET /auth/profile exposes prefs_version cursor', typeof profA.json?.prefs_version === 'number', JSON.stringify(profA.json?.prefs_version));

  // ── 3. DEEP MERGE — patching theme.primary keeps mode + secondary ─────────────
  const vBefore = profA.json.prefs_version;
  const merged = await api(A, 'PATCH', '/auth/profile', { json: { preferences: { theme: { primary: '#123456' } }, prefs_version: vBefore } });
  ok('versioned patch → 200 + advanced prefs_version', merged.status === 200 && merged.json?.prefs_version === vBefore + 1, JSON.stringify(merged.json));
  const afterMerge = await api(A, 'GET', '/auth/profile');
  const tm = afterMerge.json?.preferences?.theme || {};
  ok('deep merge kept the sibling keys a shallow spread would drop', tm.primary === '#123456' && tm.mode === 'dark' && tm.secondary === '#00aa00', JSON.stringify(tm));

  // ── 4. OPTIMISTIC LOCK — a stale-version write 409s, retry preserves both ──────
  const vNow = afterMerge.json.prefs_version;
  const first = await api(A, 'PATCH', '/auth/profile', { json: { preferences: { effects: { grain: true } }, prefs_version: vNow } });
  ok('first writer (fresh version) → 200', first.status === 200 && first.json?.prefs_version === vNow + 1, JSON.stringify(first.json));
  // A second tab still holding the OLD version tries to write a different slice.
  const stale = await api(A, 'PATCH', '/auth/profile', { json: { preferences: { ai: { enabled: false } }, prefs_version: vNow } });
  ok('stale-version write → 409 CONFLICT', stale.status === 409 && stale.json?.code === 'CONFLICT', `${stale.status} ${JSON.stringify(stale.json)}`);
  ok('409 hands back the current version + blob to re-apply onto', stale.json?.prefs_version === vNow + 1 && stale.json?.preferences?.effects?.grain === true, JSON.stringify(stale.json));
  // Re-apply the same slice onto the fresh version (what the shared hook's retry does).
  const retry = await api(A, 'PATCH', '/auth/profile', { json: { preferences: { ai: { enabled: false } }, prefs_version: stale.json.prefs_version } });
  ok('retry at the fresh version → 200', retry.status === 200, `${retry.status} ${JSON.stringify(retry.json)}`);
  const afterRace = await api(A, 'GET', '/auth/profile');
  ok('both racing slices survived (grain AND ai.enabled)',
    afterRace.json?.preferences?.effects?.grain === true && afterRace.json?.preferences?.ai?.enabled === false,
    JSON.stringify(afterRace.json?.preferences));
  // A patch WITHOUT a version still works (fire-and-forget HUD autosave path).
  const noVer = await api(A, 'PATCH', '/auth/profile', { json: { preferences: { hud: { placed: [] } } } });
  ok('versionless patch still accepted (deep-merged, no lock)', noVer.status === 200, `${noVer.status}`);
  ok('versionless patch did not drop earlier slices', (await api(A, 'GET', '/auth/profile')).json?.preferences?.effects?.grain === true);

  // ── 5. ROLE-SCOPED WIDGETS (ARCH-7.1) ──────────────────────────────────────────
  // A real WidgetDef — the publish route validates against @jkos/widgets now, so the
  // `{ id, label, kind: 'metric' }` these used to publish (not a widget at all) is refused.
  const widget = (id, label, extra = {}) => ({
    id, label, sizing: { desktop: { w: 3, h: 3 }, mobile: { w: 2, h: 3 } },
    spec: { frame: { eyebrow: label.toUpperCase() }, body: { t: 'metric', value: 7 } },
    ...extra,
  });
  const pubOpen = await api(A, 'POST', '/auth/widgets', { json: widget('w-open', 'Open') });
  ok('admin publishes an all-roles widget → ok', pubOpen.status === 200 && pubOpen.json?.ok, JSON.stringify(pubOpen.json));
  const pubAdmin = await api(A, 'POST', '/auth/widgets', { json: widget('w-admin', 'Admin Only', { allowed_roles: ['admin'] }) });
  ok('admin publishes an admin-only widget → ok', pubAdmin.status === 200 && pubAdmin.json?.ok, JSON.stringify(pubAdmin.json));

  const idsFor = (r) => (r.json?.widgets || []).map((w) => w.id).sort();
  const wA = await api(A, 'GET', '/auth/widgets');
  const wB = await api(B, 'GET', '/auth/widgets');
  const wG = await api(G, 'GET', '/auth/widgets');
  ok('admin sees BOTH widgets', JSON.stringify(idsFor(wA)) === JSON.stringify(['w-admin', 'w-open']), JSON.stringify(idsFor(wA)));
  ok('user sees only the all-roles widget', JSON.stringify(idsFor(wB)) === JSON.stringify(['w-open']), JSON.stringify(idsFor(wB)));
  ok('guest sees only the all-roles widget', JSON.stringify(idsFor(wG)) === JSON.stringify(['w-open']), JSON.stringify(idsFor(wG)));
  const adminDef = (wA.json.widgets || []).find((w) => w.id === 'w-admin');
  ok('allowed_roles round-trips to the admin workshop view', Array.isArray(adminDef?.allowed_roles) && adminDef.allowed_roles.includes('admin'), JSON.stringify(adminDef?.allowed_roles));
  const pubByUser = await api(B, 'POST', '/auth/widgets', { json: widget('w-sneaky', 'Nope') });
  ok('a non-admin cannot publish → 403', pubByUser.status === 403, `${pubByUser.status}`);
  ok('the rejected publish did not land (still 2 widgets for admin)', (await api(A, 'GET', '/auth/widgets')).json.widgets.length === 2);

  // ── 5a. PUBLISH VALIDATES — a def reaches every HUD, so the renderer's vocabulary
  //        is checked at the door, with a JSON Pointer to each problem ────────────────
  const notAWidget = await api(A, 'POST', '/auth/widgets', { json: { id: 'w-junk', label: 'Junk', kind: 'metric' } });
  ok('a def that is not a widget is refused (400 INVALID_WIDGET)', notAWidget.status === 400 && notAWidget.json?.code === 'INVALID_WIDGET', `${notAWidget.status} ${JSON.stringify(notAWidget.json)}`);
  ok('…naming each problem by JSON Pointer', (notAWidget.json?.problems || []).some((p) => p.path === '/kind' && p.code === 'unknown-prop'), JSON.stringify(notAWidget.json?.problems));
  const jsHref = await api(A, 'POST', '/auth/widgets', { json: widget('w-js', 'JS', { spec: { body: { t: 'link', text: 'Open', href: 'javascript:alert(document.cookie)' } } }) });
  ok('a javascript: href is refused at publish', jsHref.status === 400 && (jsHref.json?.problems || []).some((p) => p.path === '/spec/body/href' && p.code === 'bad-url'), JSON.stringify(jsHref.json));
  /* A widget reads only what an app DECLARES: a fetch at a suite host is a read of any
     same-site path with the viewer's session, around every dataset declaration. */
  const suiteFetch = await api(A, 'POST', '/auth/widgets', { json: widget('w-sf', 'SF', { spec: {
    sources: { items: { kind: 'fetch', url: 'https://beigeboard.jkos.net/api/beigeboard/items' } },
    body: { t: 'list', from: { src: 'items' }, item: { t: 'text', text: { src: '$', path: 'title' } } } } }) });
  ok('a fetch source at a suite host is refused at publish', suiteFetch.status === 400 && (suiteFetch.json?.problems || []).some((p) => p.path === '/spec/sources/items/url' && p.code === 'suite-url'), JSON.stringify(suiteFetch.json));
  const relFetch = await api(A, 'POST', '/auth/widgets', { json: widget('w-rf', 'RF', { spec: {
    sources: { jobs: { kind: 'fetch', url: '/api/beigeboard/items' } }, body: { t: 'text', text: 'x' } } }) });
  ok('…and so is a relative one (this origin)', relFetch.status === 400 && (relFetch.json?.problems || []).some((p) => p.path === '/spec/sources/jobs/url' && p.code === 'bad-url'), JSON.stringify(relFetch.json));
  /* A published def reaches every HUD and binds only declared server contracts: a host's
     slice (ORDECK's `systems`) is one app's in-page state, which no server declares. */
  const slice = await api(A, 'POST', '/auth/widgets', { json: widget('w-sl', 'SL', { spec: { body: { t: 'metric', value: { src: 'systems', path: 'up' } } } }) });
  ok("a binding to a host's slice is refused at publish", slice.status === 400 && (slice.json?.problems || []).some((p) => p.path === '/spec/body/value' && p.code === 'unpublishable'), JSON.stringify(slice.json));
  const unsized = await api(A, 'POST', '/auth/widgets', { json: widget('w-ns', 'NS', { sizing: undefined }) });
  ok('…and so is one without a footprint — a published widget is placed', unsized.status === 400 && (unsized.json?.problems || []).some((p) => p.path === '/sizing' && p.code === 'missing-prop'), JSON.stringify(unsized.json));
  ok('none of the refused defs landed', !idsFor(await api(A, 'GET', '/auth/widgets')).some((i) => ['w-junk', 'w-js', 'w-sf', 'w-rf', 'w-sl', 'w-ns'].includes(i)));
  const invalidEv = ((await api(A, 'GET', '/auth/events')).json?.events || []).find((e) => e.type === 'widget_publish_rejected' && JSON.parse(e.meta || '{}').id === 'w-js');
  ok('the refusal is in the audit trail, with the problem', !!invalidEv && JSON.stringify(JSON.parse(invalidEv.meta).problems).includes('/spec/body/href bad-url'), JSON.stringify(invalidEv));

  // ── 5b. REGISTRY INTEGRITY — a def the GET could not serve is never stored ─────
  /* The route used to store `JSON.stringify(def).slice(0, 20000)`: an oversized def
     was cut into invalid JSON, the POST still answered ok, and the GET's parse-guard
     dropped the row without a word — "published" and gone. Now the route refuses it
     (413) and the TABLE refuses anything the route might miss. */
  const big = await api(A, 'POST', '/auth/widgets', { json: { id: 'w-big', label: 'Big', pad: 'x'.repeat(25_000) } });
  ok('an oversized def is refused (413 WIDGET_TOO_LARGE), not truncated', big.status === 413 && big.json?.code === 'WIDGET_TOO_LARGE', `${big.status} ${JSON.stringify(big.json)}`);
  ok('the refused def is not listed', !idsFor(await api(A, 'GET', '/auth/widgets')).includes('w-big'));
  const rejectedEv = ((await api(A, 'GET', '/auth/events')).json?.events || []).find((e) => e.type === 'widget_publish_rejected');
  ok('the refusal is in the audit trail', !!rejectedEv && JSON.parse(rejectedEv.meta || '{}').id === 'w-big', JSON.stringify(rejectedEv));

  const Database = createRequire(join(__dirname, '..', 'package.json'))('better-sqlite3');
  const raw = new Database(join(tmp, 'auth.db'));
  const refuses = (sql, params) => { try { raw.prepare(sql).run(...params); return false; } catch { return true; } };
  const INS = 'INSERT INTO widget_registry (id, label, def) VALUES (?,?,?)';
  ok('the table refuses a def that is not JSON', refuses(INS, ['w-junk', 'Junk', '{"id":"w-junk",']));
  ok('the table refuses a def that is not an object', refuses(INS, ['w-arr', 'Arr', '["w-arr"]']));
  ok('the table refuses a def whose id is not the row id', refuses(INS, ['w-one', 'One', '{"id":"w-two"}']));
  ok('the table refuses an oversized def', refuses(INS, ['w-huge', 'Huge', JSON.stringify({ id: 'w-huge', pad: 'x'.repeat(25_000) })]));
  ok('the table refuses corrupting a stored def by UPDATE', refuses('UPDATE widget_registry SET def=? WHERE id=?', ['{"id":"w-open"', 'w-open']));
  ok('the table still takes a well-formed def', !refuses(INS, ['w-fine', 'Fine', '{"id":"w-fine"}']));
  // The limit is baked into the trigger at migration time — it must be the route's.
  const max = big.json?.max;
  const edge = (n) => { const head = '{"id":"w-edge","pad":"'; return head + 'x'.repeat(n - head.length - 2) + '"}'; };
  ok('the table takes a def of exactly the route\'s limit', Number.isInteger(max) && !refuses(INS, ['w-edge', 'Edge', edge(max)]), String(max));
  raw.prepare('DELETE FROM widget_registry WHERE id=?').run('w-edge');
  ok('the table refuses one character past it', refuses(INS, ['w-edge', 'Edge', edge(max + 1)]));
  raw.prepare('DELETE FROM widget_registry WHERE id=?').run('w-fine');
  raw.close();

  // ── 6. audit scoping + delegated-write attribution ─────────────────────────────
  const del = await api(null, 'POST', '/auth/token', { json: { client_id: 'prober', client_secret: 'probersecret', scope: 'beigeboard:write', on_behalf_of: aId } });
  ok('delegated service token minted on-behalf-of A → 200', del.status === 200 && !!del.json?.access_token, `${del.status} ${JSON.stringify(del.json)}`);

  const evB = await api(B, 'GET', '/auth/events');
  ok('a non-admin only sees their OWN audit events', (evB.json?.events || []).length > 0 && evB.json.events.every((e) => String(e.user_id) === bId), JSON.stringify(evB.json?.events?.map((e) => e.user_id)));
  const evA = await api(A, 'GET', '/auth/events');
  const userIds = new Set((evA.json?.events || []).map((e) => String(e.user_id)));
  ok('an admin sees the whole suite audit (multiple users)', userIds.has(aId) && userIds.has(bId), JSON.stringify([...userIds]));
  const delegationEvent = (evA.json?.events || []).find((e) => {
    try { return e.type === 'service_token' && JSON.parse(e.meta || '{}').act === aId; } catch { return false; }
  });
  ok('the delegated mint is attributed to the acting user in auth_events', !!delegationEvent, JSON.stringify((evA.json?.events || []).filter((e) => e.type === 'service_token')));

  // ── 7. UPGRADE — a deployed database booted by this code ───────────────────────
  /* Every other check here runs on a FRESH database, which can't show what a deploy does to
     rows an older build wrote. The AI switch was stored at `preferences.lazuros` and is read
     at `preferences.ai`, which defaults to ON: without migration 026 a deploy turned AI back
     on for everyone who had turned it off. And a registry row's paths come from the manifest,
     so a row seeded by an older manifest must follow it. */
  const db = new Database(join(tmp, 'auth.db'));
  const setPrefs = db.prepare('UPDATE users SET preferences=? WHERE id=?');
  const prefsOf = (id) => db.prepare('SELECT preferences FROM users WHERE id=?').get(id).preferences;
  const versionOf = (id) => db.prepare('SELECT prefs_version AS v FROM users WHERE id=?').get(id).v;
  const reboot = () => execFileSync(process.execPath, ['-e', "require('./src/db.js')"], {
    cwd: join(__dirname, '..'), env: { ...process.env, DB_PATH: join(tmp, 'auth.db'), NODE_ENV: 'test' }, stdio: 'pipe',
  });
  const age = () => db.prepare("DELETE FROM migrations WHERE id='026_ai_switch_moves'").run();
  setPrefs.run(JSON.stringify({ scheme: 'forest', lazuros: { enabled: false } }), aId);
  setPrefs.run(JSON.stringify({ lazuros: { enabled: true } }), bId);
  db.prepare("UPDATE app_registry SET health_path='/old/health', allowed_roles='admin' WHERE id='lazuros'").run();
  const before = versionOf(aId);
  age(); reboot();
  const moved = JSON.parse(prefsOf(aId));
  ok('an AI switch turned OFF before the upgrade is still off after it', moved.ai?.enabled === false && moved.scheme === 'forest', JSON.stringify(moved));
  ok('…and the write bumps prefs_version, so a stale tab cannot overwrite it', versionOf(aId) === before + 1, `${before} → ${versionOf(aId)}`);
  ok('an AI switch left ON gains nothing (on is the default)', JSON.parse(prefsOf(bId)).ai === undefined, prefsOf(bId));
  const row = db.prepare("SELECT * FROM app_registry WHERE id='lazuros'").get();
  ok("a registry row's paths follow the manifest at boot", row.health_path === '/health/lazuros', row.health_path);
  ok('…but who may reach the app is not touched', row.allowed_roles === 'admin', row.allowed_roles);
  setPrefs.run(JSON.stringify({ lazuros: { enabled: false }, ai: { enabled: true } }), aId);
  setPrefs.run('not json', bId);
  age();
  let booted = true;
  try { reboot(); } catch (e) { booted = false; console.error(String(e.stderr || e)); }
  ok('an answer already given under the new key wins', JSON.parse(prefsOf(aId)).ai.enabled === true, prefsOf(aId));
  ok('a preferences blob that is not JSON is left alone, and jkAuth still boots', booted && prefsOf(bId) === 'not json', prefsOf(bId));
  db.close();

  done();
} catch (e) {
  console.error('multiuser harness error:', e);
  fail++;
  done(1);
}
