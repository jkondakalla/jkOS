// TEST-4 · Session-lifecycle + credential security harness (the C2 rework).
//
//   node apps/jkauth/test/security.mjs
//
// Pins the six high-severity fixes from the 2026-08-26 jkAuth audit, each of
// which failed SILENTLY before — no error, just a control that wasn't there:
//   JK-A1  POST /auth/guest actually verifies GUEST_PASSWORD (it was hashed,
//          stored, and never compared), and the guest row joins the per-account
//          backoff.
//   JK-A2  reuse detection covers the token's whole life — the old prune deleted
//          rotated rows after 1 hour, so a stolen 30-day token replayed at
//          hour 2 read as 'expired' with no reuse event and no family burn.
//   JK-A3  an unremembered login now has a short server-side idle TTL, and an
//          ABSOLUTE cap ends even a continuously-refreshed family.
//   JK-A4  the TOTP secret is sealed (AES-256-GCM) at rest and enrollment is
//          REFUSED when no sealing key is configured.
//   JK-A5  the 10-session cap breaks whole-second created_at ties on id, so it
//          can no longer delete the session it was just asked to create.
//   JK-A10 logout / reuse / absolute-cap revocations TOMBSTONE the rows
//          (revoked_at + revoked_reason) instead of deleting the evidence.
//
// Section O (2026-11-16) holds registration by invitation: POST /auth/register created a
// `user` account for anyone who could reach it. An account now costs an invite an admin
// minted — hashed at rest, single-use, expiring, revocable — and migration 025's triggers
// refuse any writer that tries to create one without it.
//
// Boots the REAL server on a throwaway port + temp DB (tight TTL/grace/lockout
// knobs via env), drives it over real HTTP, and inspects the sessions table
// directly to assert what the wire cannot show (tombstones, sealed secrets).

import { spawn, spawnSync } from 'node:child_process';
import { generateKeyPairSync } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import Database from 'better-sqlite3';
import { TOTP, Secret } from 'otpauth';
import { createRequire } from 'node:module';
import { startServer, testPort } from '../../../test/lib/smoke.mjs';
const { APP_IDS } = createRequire(import.meta.url)('@jkos/suite-manifest');

const __dirname = dirname(fileURLToPath(import.meta.url));
const SERVER = join(__dirname, '..', 'server.js');

const { privateKey, publicKey } = generateKeyPairSync('rsa', {
  modulusLength: 2048,
  publicKeyEncoding: { type: 'spki', format: 'pem' },
  privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
});

let pass = 0, fail = 0;
const ok = (name, cond, extra = '') => { if (cond) { pass++; } else { fail++; console.error(`  ✗ ${name}  ${extra}`); } };
const sleep = ms => new Promise(r => setTimeout(r, ms));

const tmp = mkdtempSync(join(tmpdir(), 'jkauth-security-'));
const DB_PATH = join(tmp, 'auth.db');
// Band clear of the test-port registry (3980–3996) + discover spares (4083–4086).
const port = testPort(6100, 500);
const base = `http://127.0.0.1:${port}`;

const GUEST_PW = 'guestpass123';
// Reuse grace — replays past this are theft. ⚠️ 400 rather than 50: section C now
// asserts a benign race INSIDE the window (JK-A20), and that needs a real request
// to complete within it. At 50 ms a scheduling hiccup on a loaded machine would
// read as theft and fail the run, and a gate with false positives is worse than
// no gate. The only cost is 350 ms more sleeping before the theft replay.
const GRACE_MS = 400;
const IDLE_MS = 400;          // unremembered-session idle TTL
const ABSOLUTE_MS = 1500;     // family absolute cap

const server = startServer({ port, service: 'jkauth', args: [SERVER], env: {
    DB_PATH,
    JKOS_AUTH_PRIVATE_KEY: privateKey, JKOS_AUTH_PUBLIC_KEY: publicKey,
    COOKIE_DOMAIN: 'localhost', AUTH_ORIGIN: base, PORTAL_URL: base,
    NODE_ENV: 'test',
    GUEST_PASSWORD: GUEST_PW,
    JKOS_2FA_ENC_KEY: 'security-test-seal-key',
    REFRESH_GRACE_MS: String(GRACE_MS),
    SESSION_TTL_MS: String(IDLE_MS),
    SESSION_ABSOLUTE_TTL_MS: String(ABSOLUTE_MS),
    // 2nd failure → 60s lockout, so the backoff assert is deterministic.
    LOCKOUT_FREE: '1', LOCKOUT_BASE_MS: '60000',
    RL_CREDENTIALS: '10000', RL_REFRESH: '10000',
} });

// One cookie jar; `cookie:` overrides it for replay tests.
const jar = new Map();
function foldCookies(res) {
  for (const c of res.headers.getSetCookie?.() ?? []) {
    const pair = c.split(';')[0];
    const i = pair.indexOf('=');
    const name = pair.slice(0, i).trim(), val = pair.slice(i + 1).trim();
    if (val === '') jar.delete(name); else jar.set(name, val);
  }
}
const cookieHeader = () => [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
async function api(method, path, { json, form, cookie, noStore } = {}) {
  const h = {};
  if (cookie !== undefined) h.Cookie = cookie;
  else if (jar.size) h.Cookie = cookieHeader();
  let body;
  if (json !== undefined) { h['Content-Type'] = 'application/json'; body = JSON.stringify(json); }
  if (form !== undefined) { h['Content-Type'] = 'application/x-www-form-urlencoded'; body = new URLSearchParams(form).toString(); }
  const res = await fetch(base + path, { method, headers: h, body, redirect: 'manual' });
  if (!noStore) foldCookies(res);
  const text = await res.text();
  let data = null; try { data = JSON.parse(text); } catch { /* HTML */ }
  // `setCookie` is returned RAW so an assertion can ask what a response issued.
  // The jar folds cookies away; a test about who may MINT one needs the header.
  return { status: res.status, json: data, text, setCookie: res.headers.getSetCookie?.() ?? [] };
}
function done() {
  server.stop();
  try { rmSync(tmp, { recursive: true, force: true }); } catch { /* best effort */ }
  if (fail && server.log()) console.error('\n── server log ──\n' + server.log());
  console.log(`\nsecurity: ${pass} passed, ${fail} failed`);
  process.exit(fail ? 1 : 0);
}

try {
  const up = await server.ready();
  if (!up.ok) {
    fail++;
    console.error(`jkAuth never became healthy — ${up.why}:\n` + server.log());
    done();
  }
  const db = new Database(DB_PATH);
  const refreshCookieName = () => [...jar.keys()].find(k => k.startsWith('jkos_refresh'));

  // ── A · JK-A1: the guest credential is real ────────────────────────────────
  let r = await api('POST', '/auth/guest', { json: {}, noStore: true });
  ok('guest with no password → 401', r.status === 401, `got ${r.status}`);
  r = await api('POST', '/auth/guest', { json: { password: 'wrong' }, noStore: true });
  ok('guest with wrong password → 401', r.status === 401, `got ${r.status}`);
  ok('failed guest attempt is counted on the row',
    db.prepare("SELECT failed_attempts FROM users WHERE email='guest@jkos.net'").get().failed_attempts >= 1);
  ok('guest_login_fail is audited',
    !!db.prepare("SELECT 1 FROM auth_events WHERE type='guest_login_fail'").get());
  r = await api('POST', '/auth/guest', { json: { password: 'wrong' }, noStore: true });
  r = await api('POST', '/auth/guest', { json: { password: GUEST_PW }, noStore: true });
  ok('guest backoff: correct password during lockout → 429', r.status === 429, `got ${r.status}`);
  db.prepare("UPDATE users SET failed_attempts=0, lockout_until=NULL WHERE email='guest@jkos.net'").run();
  r = await api('POST', '/auth/guest', { json: { password: GUEST_PW }, noStore: true });
  ok('guest with the real password → 200 + guest role', r.status === 200 && r.json?.user?.role === 'guest');

  // ── B · register the working account (first real user → admin) ─────────────
  r = await api('POST', '/auth/register', { json: { email: 'alice@x.net', password: 'password-a1', name: 'Alice' } });
  ok('register → 201', r.status === 201, `got ${r.status}`);

  // Invites for the accounts later sections register, minted now while alice's session is
  // young (section C burns it, and SESSION_ABSOLUTE_TTL_MS here is 1.5 s). Minting hashes
  // nothing, so this costs section C's clock a few milliseconds.
  const mint = async (note) => (await api('POST', '/auth/invites', { json: note ? { note } : {} }));
  const pool = [];
  for (let i = 0; i < 4; i++) pool.push((await mint(`pool ${i}`)).json?.code);
  const invite = () => pool.shift();
  const minted = await mint('for section O');
  const revokedInvite = await mint('revoked before use');
  const revokeRes = await api('POST', '/auth/invites/revoke', { json: { id: revokedInvite.json?.invite?.id } });
  const revokeAgain = await api('POST', '/auth/invites/revoke', { json: { id: revokedInvite.json?.invite?.id } });
  const expiringInvite = await mint('backdated in section O');
  const namedInvite = await mint('spent by hand in section O');
  const racedInvite = await mint('raced in section O');
  // A GET that asks for JSON by its Accept header, as a script would.
  const getJson = async (path, cookie) => {
    const res = await fetch(base + path, { headers: { Cookie: cookie, Accept: 'application/json' }, redirect: 'manual' });
    return { status: res.status, json: await res.json().catch(() => null) };
  };
  const listed = await api('GET', '/auth/invites');
  const listedJson = (await getJson('/auth/invites', cookieHeader())).json;
  const adminId = db.prepare("SELECT id FROM users WHERE email='alice@x.net'").get().id;

  // ── C · JK-A2 + JK-A10: reuse is detected past the grace window, and burns
  //        the family as a TOMBSTONE ────────────────────────────────────────────
  const stolen = jar.get(refreshCookieName());       // the token a thief copied
  r = await api('POST', '/auth/refresh', { json: {} });
  ok('legitimate rotation → ok', r.status === 200 && r.json?.ok === true);

  // JK-A20 — a benign race on a NAVIGATION is not a sign-out. Same replay as the
  // theft assertion below, but INSIDE the grace window and on a server-rendered
  // GET, which is the shape two restored tabs or a double-clicked link produce.
  // The pre-rotation cookie alone: no access token, so the route has to go
  // through `tryRotate`, lose the claim, and decide what a loss means.
  // ⚠️ This FAILED against the pre-fix code with a 302 to /auth/login — the
  // dashboard → login → dashboard bounce, for a user who never stopped being
  // signed in.
  r = await api('GET', '/auth/dashboard', { cookie: `${refreshCookieName()}=${stolen}`, noStore: true });
  ok('losing a rotation race on a GET navigation still renders the portal',
    r.status === 200, `got ${r.status} → ${r.text.slice(0, 80)}`);
  ok('the race loser reissues NO cookies — only the winner may mint a refresh token',
    r.setCookie.length === 0, JSON.stringify(r.setCookie));

  await sleep(GRACE_MS + 150);                        // well past the race grace
  r = await api('POST', '/auth/refresh', { json: {}, cookie: `${refreshCookieName()}=${stolen}`, noStore: true });
  ok('rotated token replayed after grace → SESSION_REVOKED', r.status === 401 && r.json?.code === 'SESSION_REVOKED',
    `got ${r.status} ${r.json?.code}`);
  const aliceId = db.prepare("SELECT id FROM users WHERE email='alice@x.net'").get().id;
  const burned = db.prepare('SELECT * FROM sessions WHERE user_id=?').all(aliceId);
  ok('the burned family is tombstoned, not deleted',
    burned.length >= 2 && burned.every(s => s.revoked_at && s.revoked_reason === 'reuse'),
    JSON.stringify(burned.map(s => s.revoked_reason)));
  ok('refresh_reuse is audited',
    !!db.prepare("SELECT 1 FROM auth_events WHERE type='refresh_reuse' AND user_id=?").get(aliceId));
  jar.clear();

  // ── D · JK-A3: an unremembered login expires server-side ───────────────────
  r = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1', remember_me: false } });
  ok('unremembered login → 200', r.status === 200);
  await sleep(IDLE_MS + 250);
  r = await api('POST', '/auth/refresh', { json: {} });
  ok('unremembered session is DEAD server-side after its idle TTL',
    r.status === 401 && r.json?.code === 'SESSION_EXPIRED', `got ${r.status} ${r.json?.code}`);
  jar.clear();

  // ── E · JK-A3: the absolute cap ends a continuously-refreshed family ───────
  r = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1', remember_me: true } });
  ok('remembered login → 200', r.status === 200);
  await sleep(200);
  r = await api('POST', '/auth/refresh', { json: {} });
  ok('rotation inside the absolute window → ok', r.status === 200 && r.json?.ok === true);
  await sleep(ABSOLUTE_MS);
  r = await api('POST', '/auth/refresh', { json: {} });
  ok('rotation past the absolute cap → SESSION_EXPIRED',
    r.status === 401 && r.json?.code === 'SESSION_EXPIRED', `got ${r.status} ${r.json?.code}`);
  ok('the capped family is tombstoned absolute_timeout',
    !!db.prepare("SELECT 1 FROM sessions WHERE user_id=? AND revoked_reason='absolute_timeout'").get(aliceId));
  ok('session_absolute_timeout is audited',
    !!db.prepare("SELECT 1 FROM auth_events WHERE type='session_absolute_timeout' AND user_id=?").get(aliceId));
  jar.clear();

  // ── F · JK-A5: the cap keeps the NEWEST sessions under same-second ties ────
  for (let i = 0; i < 11; i++) {
    r = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1', remember_me: true } });
  }
  ok('11th rapid login still holds a working session (cap did not eat it)',
    (await api('POST', '/auth/refresh', { json: {} })).status === 200);
  const active = db.prepare(
    'SELECT COUNT(*) AS c FROM sessions WHERE user_id=? AND rotated_at IS NULL AND revoked_at IS NULL').get(aliceId).c;
  ok('active sessions capped at 10', active === 10, `got ${active}`);

  // ── G · JK-A10: logout tombstones ──────────────────────────────────────────
  r = await api('POST', '/auth/logout', { json: {} });
  ok('logout → ok', r.status === 200);
  ok('logout left tombstones, not a hole',
    !!db.prepare("SELECT 1 FROM sessions WHERE user_id=? AND revoked_reason='logout'").get(aliceId));
  jar.clear();

  // ── H · JK-A4: the TOTP secret is sealed at rest, and still works ──────────
  r = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
  r = await api('POST', '/auth/2fa/totp/setup', { form: {} });
  const secretB32 = r.text.match(/<p class="secret-key">([A-Z2-7]+)<\/p>/)?.[1];
  ok('setup page carries a plaintext base32 secret for the human', !!secretB32);
  const storedSecret = db.prepare('SELECT totp_secret FROM users WHERE id=?').get(aliceId).totp_secret;
  ok('the STORED secret is sealed (enc:v1:), not plaintext',
    typeof storedSecret === 'string' && storedSecret.startsWith('enc:v1:') && !storedSecret.includes(secretB32 || '@'),
    String(storedSecret).slice(0, 24));
  const totp = new TOTP({ algorithm: 'SHA1', digits: 6, period: 30, secret: Secret.fromBase32(secretB32) });
  r = await api('POST', '/auth/2fa/totp/enable', { form: { code: totp.generate() } });
  ok('enable with a real code → recovery codes page', r.status === 200 && /recovery/i.test(r.text));
  jar.clear();
  r = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
  ok('login now challenges for the second factor', r.json?.code === 'TWO_FACTOR_REQUIRED', JSON.stringify(r.json));
  r = await api('POST', '/auth/login/2fa', { json: { pending_token: r.json?.pending_token, code: totp.generate() } });
  ok('2FA login verifies against the SEALED secret', r.status === 200 && r.json?.user?.email === 'alice@x.net',
    `got ${r.status}`);

  // ── H2 · JK-A19: a TOTP code is single-use inside its own window ───────────
  // Re-uses the enrolled authenticator from H. A code used to stay valid for the
  // whole ±1-step window (~90 s), so one seen over a shoulder could be replayed.
  {
    // The NEXT window's code, not this one's: section H already burned the
    // current step, and asking for it again here would be testing the replay
    // guard by accident rather than the happy path. window:1 accepts +1 step.
    const reuse = totp.generate({ timestamp: Date.now() + 30_000 });
    jar.clear();
    let a = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
    a = await api('POST', '/auth/login/2fa', { json: { pending_token: a.json?.pending_token, code: reuse } });
    ok('a fresh TOTP code completes login', a.status === 200, `got ${a.status}`);
    jar.clear();
    let b = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
    b = await api('POST', '/auth/login/2fa', { json: { pending_token: b.json?.pending_token, code: reuse } });
    ok('REPLAYING that same code is refused', b.status === 401, `got ${b.status}`);

    // ── JK-A7: the refused codes fed the per-account throttle ───────────────
    // LOCKOUT_FREE=1, so the first failure is free and the SECOND arms the
    // backoff — the point being that these are 2FA failures, which used to be
    // counted nowhere at all.
    db.prepare("UPDATE users SET failed_attempts=0, lockout_until=NULL WHERE email='alice@x.net'").run();
    let c;
    for (let i = 0; i < 2; i++) {
      jar.clear();
      c = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
      c = await api('POST', '/auth/login/2fa', { json: { pending_token: c.json?.pending_token, code: '000000' } });
    }
    ok('wrong 2FA codes increment the ACCOUNT throttle',
      db.prepare("SELECT failed_attempts AS n FROM users WHERE email='alice@x.net'").get().n >= 2);
    // …and the lockout those failures armed now bites at the PASSWORD step, with
    // the correct password: the account is throttled, not merely this endpoint.
    // Guessing the second factor can no longer be reset by re-authenticating.
    jar.clear();
    c = await api('POST', '/auth/login', { json: { email: 'alice@x.net', password: 'password-a1' } });
    ok('and the account is locked out even with the RIGHT password',
      c.status === 429 && c.json?.code === 'ACCOUNT_LOCKED', `${c.status} ${JSON.stringify(c.json)}`);
    db.prepare("UPDATE users SET failed_attempts=0, lockout_until=NULL WHERE email='alice@x.net'").run();
    jar.clear();
  }

  // ── H3 · JK-A16: an over-long meta stays PARSEABLE ─────────────────────────
  {
    const rows = db.prepare('SELECT meta FROM auth_events WHERE meta IS NOT NULL').all();
    let parsed = 0;
    for (const row of rows) { try { JSON.parse(row.meta); parsed++; } catch { /* counted below */ } }
    ok('every audit record with meta is valid JSON', parsed === rows.length,
      `${rows.length - parsed} of ${rows.length} unparseable`);
  }

  // ── I · JK-A4, fail closed: no key → no enrollment ─────────────────────────
  {
    const port2 = testPort(6601, 500), base2 = `http://127.0.0.1:${port2}`;
    let log2 = '';
    const env2 = { ...process.env, PORT: String(port2), DB_PATH: join(tmp, 'auth2.db'),
      JKOS_AUTH_PRIVATE_KEY: privateKey, JKOS_AUTH_PUBLIC_KEY: publicKey,
      COOKIE_DOMAIN: 'localhost', AUTH_ORIGIN: base2, PORTAL_URL: base2, NODE_ENV: 'test',
      RL_CREDENTIALS: '10000' };
    delete env2.JKOS_2FA_ENC_KEY;
    const c2 = spawn(process.execPath, [SERVER], { env: env2, stdio: ['ignore', 'pipe', 'pipe'] });
    c2.stdout.on('data', d => { log2 += d; }); c2.stderr.on('data', d => { log2 += d; });
    try {
      let up = false;
      for (let i = 0; i < 60 && !up; i++) {
        try { up = (await fetch(base2 + '/health')).ok; } catch { /* not up */ }
        if (!up) await sleep(100);
      }
      ok('keyless instance boots', up, log2);
      const reg = await fetch(base2 + '/auth/register', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email: 'bob@x.net', password: 'password-b1' }),
      });
      const cookies = (reg.headers.getSetCookie?.() ?? []).map(c => c.split(';')[0]).join('; ');
      const setup = await fetch(base2 + '/auth/2fa/totp/setup', {
        method: 'POST', headers: { Cookie: cookies, 'Content-Type': 'application/x-www-form-urlencoded' }, body: '',
      });
      ok('TOTP enrollment WITHOUT a sealing key → 503, not plaintext', setup.status === 503, `got ${setup.status}`);
    } finally {
      try { c2.kill('SIGKILL'); } catch { /* gone */ }
    }
  }

  // ── J · JK-A23: a mangled JKOS_SERVICE_CLIENTS refuses to BOOT ─────────────
  // The parser used to `continue` past a malformed entry, so a secret containing
  // a ',' or ':' produced a client that either silently did not exist or existed
  // with the wrong secret and the wrong grant. Both are invisible at runtime.
  {
    const bad = spawn(process.execPath, [SERVER], {
      env: {
        ...process.env, PORT: String(port + 502), DB_PATH: join(tmp, 'auth3.db'),
        JKOS_AUTH_PRIVATE_KEY: privateKey, JKOS_AUTH_PUBLIC_KEY: publicKey,
        COOKIE_DOMAIN: 'localhost', NODE_ENV: 'test',
        // A secret with a ':' in it — the entry cuts, and the tail parses as scopes.
        JKOS_SERVICE_CLIENTS: 'myworker:sec:ret:beigeboard:write',
      },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let badLog = '';
    bad.stdout.on('data', d => { badLog += d; }); bad.stderr.on('data', d => { badLog += d; });
    const code = await new Promise((resolve) => {
      bad.on('exit', resolve);
      setTimeout(() => { try { bad.kill('SIGKILL'); } catch { /* gone */ } resolve('timeout'); }, 8000);
    });
    ok('a malformed service-client entry refuses to boot', code !== 0 && code !== 'timeout', `exit ${code}`);
    ok('and it names the position without printing the secret',
      /entry #1/.test(badLog) && !badLog.includes('sec:ret'), badLog.slice(-200));
  }

  // ── K · C6: the server-rendered HTML escapes what it interpolates ─────────
  // views.js renders user-controlled values (name, email) into markup, and the
  // nonce CSP is defence in depth, not a substitute for escaping.
  {
    // util.js loads db.js, which opens and migrates whatever DB_PATH names: without this, the
    // developer's own ./jkos-auth.db.
    process.env.DB_PATH = join(tmp, 'util.db');
    const { escHtml, jsonForScript } = await import('../src/util.js').then(m => m.default ?? m);
    ok('escHtml neutralises tags, quotes and ampersands',
      escHtml(`<img src=x onerror='p'>&"`) === '&lt;img src=x onerror=&#39;p&#39;&gt;&amp;&quot;',
      escHtml(`<img src=x onerror='p'>&"`));
    ok('escHtml escapes & FIRST (no double-escaping)', escHtml('&lt;') === '&amp;lt;', escHtml('&lt;'));
    // ⚠️ JSON.stringify alone is NOT safe inside <script>: it leaves `<` alone,
    // so a value containing `</script>` ends the element.
    ok('jsonForScript cannot break out of a script block',
      !jsonForScript('</script><script>alert(1)//').includes('</script>'),
      jsonForScript('</script><script>alert(1)//'));

    // And the rendered pages actually use them: a registered name full of markup
    // must come back escaped, not live.
    jar.clear();
    const evil = '<img src=x onerror=alert(1)>';
    await api('POST', '/auth/register', { json: { email: 'evil@x.net', password: 'password-e1', name: evil, invite: invite() } });
    const page = await api('GET', '/auth/dashboard');
    ok('a markup-laden display name renders escaped on the dashboard',
      page.text.includes('&lt;img src=x') && !page.text.includes('<img src=x onerror'),
      page.text.slice(0, 160));
    // The CLIENT half of the same page: its script fills the app launcher from
    // /auth/apps. It once concatenated each registry row's name and origin into
    // innerHTML — an HTML sink for data on the identity provider's own origin. Held
    // generally, not to that one line: every innerHTML the page's script assigns must
    // be a constant string literal; anything built from data goes in as nodes.
    const sinks = [...page.text.matchAll(/\.innerHTML\s*=\s*([^;]+);/g)].map((m) => m[1].trim());
    const dynamic = sinks.filter((rhs) => !/^'[^'\\]*'$/.test(rhs));
    ok('the dashboard script assigns innerHTML only constant strings (data goes in as nodes)',
      sinks.length > 0 && dynamic.length === 0, JSON.stringify(dynamic));
  }

  // ── L · C7: the audience claim is now VERIFIED, not merely minted ─────────
  // One cookie goes to every *.jkos.net host, so `aud` is the containment that
  // stops a token minted for one app being spent at another. jkAuth minted it
  // and — the embarrassing half of JK-A14 — did not check it itself.
  {
    const { default: jwt } = await import('jsonwebtoken');
    // A fresh account: alice has TOTP on by now, so a password login there is a
    // challenge rather than a session.
    jar.clear();
    await api('POST', '/auth/register', { json: { email: 'aud@x.net', password: 'password-u1', invite: invite() } });
    const good = jar.get([...jar.keys()].find(k => k.startsWith('jkos_token')));
    const claims = JSON.parse(Buffer.from(good.split('.')[1], 'base64url').toString());
    ok('the access token carries an aud including jkAuth itself',
      [].concat(claims.aud || []).includes('auth'), JSON.stringify(claims.aud));

    // A token that is valid in every way EXCEPT its audience must be refused.
    const foreign = jwt.sign(
      { sub: String(claims.sub), email: claims.email, role: claims.role, scope: claims.scope },
      privateKey,
      { algorithm: 'RS256', issuer: 'jkos-auth', keyid: '1', audience: 'beigeboard', expiresIn: '5m' });
    const cookieName = [...jar.keys()].find(k => k.startsWith('jkos_token'));
    const r2 = await api('GET', '/auth/me', { cookie: `${cookieName}=${foreign}`, noStore: true });
    ok('a token minted for ANOTHER app is rejected here', r2.status === 401, `got ${r2.status}`);
  }

  // ── M · C4/WV-4: the write grant is a LADDER, so a caller can ask for less ─
  // The finding: `<app>:write` was one indivisible scope, so a client that
  // needed to create one row had to be handed the right to delete every row.
  {
    const { weaveWriteGate } = await import('@jkos/weave/server');
    const gate = weaveWriteGate({ scope: 'beigeboard:write' });
    const runGate = (user, method) => new Promise((resolve) => {
      const res = {
        statusCode: 200,
        status(c) { this.statusCode = c; return this; },
        json() { resolve(this.statusCode); return this; },
        setHeader() { return this },
      };
      gate({ method, user }, res, () => resolve(200));
    });

    const creator = { role: 'user', sub: '1', scope: ['beigeboard:read', 'beigeboard:create'] };
    ok('a create-only grant may POST', await runGate(creator, 'POST') === 200);
    ok('…and is REFUSED a DELETE', await runGate(creator, 'DELETE') === 403);
    ok('…and is REFUSED a PATCH', await runGate(creator, 'PATCH') === 403);

    // Backward compatibility is the reason the blanket scope survives: every
    // token minted before the ladder existed carries only `write`.
    const legacy = { role: 'user', sub: '1', scope: ['beigeboard:read', 'beigeboard:write'] };
    for (const m of ['POST', 'PATCH', 'DELETE']) {
      ok(`a legacy blanket write still passes ${m}`, await runGate(legacy, m) === 200);
    }

    // And a full human login carries the whole ladder — least privilege is not
    // "the owner may not delete his own rows".
    const claims = JSON.parse(Buffer.from(
      jar.get([...jar.keys()].find(k => k.startsWith('jkos_token'))).split('.')[1], 'base64url').toString());
    for (const verb of ['read', 'write', 'create', 'update', 'delete']) {
      ok(`a signed-in user's token carries beigeboard:${verb}`,
        (claims.scope || []).includes(`beigeboard:${verb}`), JSON.stringify(claims.scope));
    }
  }

  // ── N · D1: the grant is DERIVED from what capability docs declare ────────
  // jkAuth used to mint read/write/create/update/delete/admin for EVERY registry
  // app a role could reach — `ordeck:delete`, `auth:admin` — scopes nothing declares
  // and nothing checks. It now grants only what @jkos/suite-manifest's generated
  // copy of the capability docs says each app declares.
  {
    jar.clear();
    await api('POST', '/auth/register', { json: { email: 'grant@x.net', password: 'password-g1', invite: invite() } });
    const userScope = JSON.parse(Buffer.from(
      jar.get([...jar.keys()].find(k => k.startsWith('jkos_token'))).split('.')[1], 'base64url').toString()).scope || [];
    ok('a user still carries the full ladder for an app that DECLARES writes (beigeboard)',
      ['read', 'write', 'create', 'update', 'delete'].every((v) => userScope.includes(`beigeboard:${v}`)), JSON.stringify(userScope));
    ok('…but no write scope for an app that declares none (ordeck, auth)',
      !userScope.some((s) => /^(ordeck|auth):(write|create|update|delete)$/.test(s)), JSON.stringify(userScope));
    ok('…while reads of every reachable app survive (ordeck:read)', userScope.includes('ordeck:read'), JSON.stringify(userScope));

    // Admin claims through the REAL roleClaims over a freshly seeded registry.
    const adminDb = join(tmp, 'grant-admin.db');
    const probe = spawnSync(process.execPath, ['-e',
      "process.stdout.write(JSON.stringify(require('./src/db.js').roleClaims('admin')))"],
      { cwd: join(__dirname, '..'), env: { ...process.env, DB_PATH: adminDb, NODE_ENV: 'test' }, encoding: 'utf8' });
    const adminClaims = (() => { try { return JSON.parse(probe.stdout.trim().split('\n').pop()); } catch { return {}; } })();
    const adminScope = adminClaims.scope || [];
    ok('an admin gets <app>:admin where the app DECLARES an admin surface (kouros)',
      adminScope.includes('kouros:admin'), probe.stdout + probe.stderr);
    // A retired app must not go on appearing in every token: each audience and scope
    // names an app the manifest declares (`suite:` is the one suite-wide prefix).
    const declared = new Set(APP_IDS);
    ok('…and every audience and scope names a DECLARED app — nothing for a retired one',
      adminScope.length > 0 && adminScope.every((s) => declared.has(s.split(':')[0]) || s.startsWith('suite:'))
        && (adminClaims.aud || []).every((a) => declared.has(a)), JSON.stringify(adminClaims));
    ok('…and NOT for apps that declare none (beigeboard, ordeck, auth, jkdeploy)',
      !adminScope.some((s) => /^(beigeboard|ordeck|auth|jkdeploy|staging):admin$/.test(s)), JSON.stringify(adminScope));
    ok('…and suite:admin is unchanged', adminScope.includes('suite:admin'), JSON.stringify(adminScope));

    // A service client configured with a scope nothing declares refuses to BOOT.
    const bootWith = async (clients, n) => {
      const c = spawn(process.execPath, [SERVER], {
        env: { ...process.env, PORT: String(port + 510 + n), DB_PATH: join(tmp, `grant-boot-${n}.db`),
          JKOS_AUTH_PRIVATE_KEY: privateKey, JKOS_AUTH_PUBLIC_KEY: publicKey,
          COOKIE_DOMAIN: 'localhost', NODE_ENV: 'test', JKOS_SERVICE_CLIENTS: clients },
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      let log = '';
      c.stdout.on('data', d => { log += d; }); c.stderr.on('data', d => { log += d; });
      const code = await new Promise((resolve) => {
        c.on('exit', resolve);
        setTimeout(() => { try { c.kill('SIGKILL'); } catch { /* gone */ } resolve('timeout'); }, 8000);
      });
      return { code, log };
    };
    const typo = await bootWith('myworker:0123456789abcdef:beigeboard:wirte', 1);
    ok('a typo\'d verb (beigeboard:wirte) refuses to boot, naming the scope',
      typo.code !== 0 && typo.code !== 'timeout' && typo.log.includes("'beigeboard:wirte' is not grantable"), typo.log.slice(-300));
    const undeclared = await bootWith('myworker:0123456789abcdef:ordeck:write', 2);
    ok('a scope for an app that declares no writes (ordeck:write) refuses to boot',
      undeclared.code !== 0 && undeclared.code !== 'timeout' && undeclared.log.includes("'ordeck:write' is not grantable"), undeclared.log.slice(-300));
    // ⚠️ A secret containing ':' with no scopes after it cuts into a tail that passes
    // the <app>:<verb> shape — and that tail IS part of the secret.
    const leaky = await bootWith('myworker:pp:qq:rr', 3);
    ok('an unknown-app scope refuses to boot WITHOUT printing it (it may be a secret fragment)',
      leaky.code !== 0 && leaky.code !== 'timeout' && !leaky.log.includes('qq:rr') && /scope #1 names no suite app/.test(leaky.log), leaky.log.slice(-300));
    const fine = await bootWith('myworker:0123456789abcdef:beigeboard:create', 4);
    ok('a declared-ladder scope (beigeboard:create) boots', fine.code === 'timeout', `exit ${fine.code}: ${fine.log.slice(-200)}`);
  }

  // ── O · registration is by invitation ─────────────────────────────────────
  // POST /auth/register made a `user` account (aud: BeigeBoard, KourOS) for anyone who
  // could reach the endpoint. Section B is the one exception that stays: with no real
  // account in the database, alice registered without an invite and became the admin.
  {
    const users = () => db.prepare('SELECT COUNT(*) AS c FROM users').get().c;
    const events = (type) => db.prepare('SELECT user_id, meta FROM auth_events WHERE type=? ORDER BY id').all(type)
      .map((e) => ({ user_id: e.user_id, ...JSON.parse(e.meta || '{}') }));
    const inviteRow = (id) => db.prepare('SELECT * FROM registration_invites WHERE id=?').get(id);
    const reg = (body, opts = {}) => api('POST', '/auth/register', { json: body, ...opts });
    const code = minted.json?.code;
    const inviteId = minted.json?.invite?.id;

    // The admin's side, recorded right after section B.
    ok('an admin mints an invite: 201 with a 43-character code and a link carrying it',
      minted.status === 201 && /^[A-Za-z0-9_-]{43}$/.test(code || '') && minted.json?.url === `${base}/auth/register?invite=${code}`,
      JSON.stringify(minted.json));
    ok('the invite expires, about a week out',
      Math.abs(Date.parse(minted.json?.invite?.expires_at) - Date.now() - 7 * 86400000) < 60000, minted.json?.invite?.expires_at);
    ok('the code is stored only as a sha256: no column of the row holds it',
      !!inviteRow(inviteId) && !Object.values(inviteRow(inviteId)).includes(code) && /^[0-9a-f]{64}$/.test(inviteRow(inviteId).code_hash));
    ok('minting is audited, naming the admin and the invite — and not the code',
      events('invite_minted').some((e) => e.invite === inviteId && e.user_id === adminId)
        && !db.prepare('SELECT 1 FROM auth_events WHERE meta LIKE ?').get(`%${code}%`));
    ok('the list shows every invite and never a code or its hash',
      Array.isArray(listedJson?.invites) && listedJson.invites.some((i) => i.id === inviteId && i.state === 'open')
        && !JSON.stringify(listedJson).includes(code) && !JSON.stringify(listedJson).includes('code_hash'), JSON.stringify(listedJson).slice(0, 200));
    ok('the admin page renders the list', listed.status === 200 && listed.text.includes('Every invite'), `got ${listed.status}`);
    ok('an admin revokes an unspent invite, once (the second try is a 404), and it is audited',
      revokeRes.status === 200 && revokeAgain.status === 404
        && events('invite_revoked').some((e) => e.invite === revokedInvite.json?.invite?.id), `got ${revokeRes.status}, ${revokeAgain.status}`);

    // Refusals. Each leaves no account, no session and an audit row saying why.
    jar.clear();
    const before = users();
    r = await reg({ email: 'nobody@x.net', password: 'password-n1' });
    ok('no invite → 403 INVITE_REQUIRED, no account, no session cookie',
      r.status === 403 && r.json?.code === 'INVITE_REQUIRED' && users() === before && r.setCookie.length === 0, `got ${r.status} ${JSON.stringify(r.json)}`);
    r = await reg({ email: 'nobody@x.net', password: 'password-n1', invite: 'A'.repeat(43) });
    ok('an unknown code → 403 INVITE_INVALID', r.status === 403 && r.json?.code === 'INVITE_INVALID' && users() === before, `got ${r.status}`);
    r = await reg({ email: 'alice@x.net', password: 'password-n1' });
    ok('without an invite the answer does not depend on the email: a taken address is 403, not 409',
      r.status === 403, `got ${r.status}`);
    r = await reg({ email: 'nobody@x.net', password: 'password-n1', invite: revokedInvite.json?.code });
    ok('a revoked invite → 403', r.status === 403 && users() === before, `got ${r.status}`);
    db.prepare('UPDATE registration_invites SET expires_at=? WHERE id=?')
      .run(new Date(Date.now() - 1000).toISOString(), expiringInvite.json?.invite?.id);
    r = await reg({ email: 'nobody@x.net', password: 'password-n1', invite: expiringInvite.json?.code });
    ok('an expired invite → 403', r.status === 403 && users() === before, `got ${r.status}`);
    r = await api('POST', '/auth/register', { form: { email: 'nobody@x.net', password: 'password-n1', name: 'N' } });
    ok('the form post is refused the same way (403 page, no account)', r.status === 403 && users() === before, `got ${r.status}`);
    const whys = events('register_refused').map((e) => e.why);
    ok('every refusal is audited with its reason',
      ['missing', 'unknown', 'revoked', 'expired'].every((w) => whys.includes(w)), JSON.stringify(whys));

    // The pages say the same thing the route enforces.
    r = await api('GET', '/auth/register');
    ok('GET /auth/register without an invite draws no registration form', r.status === 200 && !r.text.includes('action="/auth/register"'));
    r = await api('GET', '/auth/register?invite=' + 'B'.repeat(43));
    ok('GET /auth/register with a dead invite → 403, no form', r.status === 403 && !r.text.includes('action="/auth/register"'), `got ${r.status}`);
    r = await api('GET', '/auth/register?invite=' + code);
    ok('GET /auth/register with a live invite draws the form carrying it',
      r.status === 200 && r.text.includes('action="/auth/register"') && r.text.includes(`name="invite" value="${code}"`));
    ok('…and looking at the page spends nothing', inviteRow(inviteId).used_at === null);
    r = await api('GET', '/auth/login');
    ok('the sign-in page no longer links to registration', !r.text.includes('href="/auth/register'));

    // A mistake costs the invitee nothing: the invite is spent only with the account.
    r = await reg({ email: 'alice@x.net', password: 'password-n1', invite: code });
    ok('a taken email with a live invite → 409, and the invite is still unspent', r.status === 409 && inviteRow(inviteId).used_at === null, `got ${r.status}`);
    r = await reg({ email: 'olive@x.net', password: 'short', invite: code });
    ok('a refused password → 400, and the invite is still unspent', r.status === 400 && inviteRow(inviteId).used_at === null, `got ${r.status}`);

    // Spending it.
    r = await reg({ email: 'olive@x.net', password: 'password-o1', invite: code });
    const olive = db.prepare("SELECT * FROM users WHERE email='olive@x.net'").get();
    ok('a live invite → 201 and a `user` account, signed in', r.status === 201 && r.json?.user?.role === 'user' && olive?.role === 'user' && jar.size > 0, `got ${r.status}`);
    const spent = inviteRow(inviteId);
    ok('the invite is spent: when, for which email, and which account it made',
      !!spent.used_at && spent.used_email === 'olive@x.net' && spent.used_by === olive?.id, JSON.stringify(spent));
    ok('spending is audited against the new account, and `register` names the invite',
      events('invite_spent').some((e) => e.invite === inviteId && e.user_id === olive?.id)
        && events('register').some((e) => e.invite === inviteId && e.user_id === olive?.id && e.role === 'user'));
    const oliveCookie = cookieHeader();
    jar.clear();
    r = await reg({ email: 'second@x.net', password: 'password-s1', invite: code });
    ok('the same invite a second time → 403, and no second account',
      r.status === 403 && r.json?.code === 'INVITE_INVALID' && !db.prepare("SELECT 1 FROM users WHERE email='second@x.net'").get(), `got ${r.status}`);
    ok('…audited as used', events('register_refused').some((e) => e.why === 'used' && e.invite === inviteId));

    // Two people racing for one invite: one account.
    const raced = racedInvite.json?.code;
    const [r1, r2] = await Promise.all([
      reg({ email: 'race1@x.net', password: 'password-r1', invite: raced }, { noStore: true }),
      reg({ email: 'race2@x.net', password: 'password-r2', invite: raced }, { noStore: true }),
    ]);
    ok('two concurrent registrations on one invite make exactly one account',
      [r1.status, r2.status].sort().join() === '201,403'
        && db.prepare("SELECT COUNT(*) AS c FROM users WHERE email LIKE 'race%'").get().c === 1, `got ${r1.status}, ${r2.status}`);

    // Who may mint.
    r = await api('POST', '/auth/invites', { json: {}, cookie: oliveCookie, noStore: true });
    ok('a `user` cannot mint an invite → 403', r.status === 403 && r.json?.action === 'invites:manage', `got ${r.status}`);
    r = await getJson('/auth/invites', oliveCookie);
    ok('…or list them → 403', r.status === 403, `got ${r.status}`);
    r = await api('POST', '/auth/invites/revoke', { json: { id: 1 }, cookie: oliveCookie, noStore: true });
    ok('…or revoke one → 403', r.status === 403, `got ${r.status}`);
    r = await api('POST', '/auth/invites', { json: {}, cookie: '', noStore: true });
    ok('nobody signed in → 401', r.status === 401, `got ${r.status}`);
    const g = await api('POST', '/auth/guest', { json: { password: GUEST_PW }, noStore: true });
    r = await api('POST', '/auth/invites', { json: {}, cookie: g.setCookie.map((c) => c.split(';')[0]).join('; '), noStore: true });
    ok('a guest cannot mint → 403', g.status === 200 && r.status === 403, `got ${g.status}, ${r.status}`);

    // The table holds the rule against any other writer (migration 025's triggers).
    const refuses = (sql, ...params) => { try { db.prepare(sql).run(...params); return false; } catch (e) { return /registration_invites|users:/.test(e.message); } };
    const nowIso = new Date().toISOString();
    ok('trigger: a spent invite cannot be spent again, or re-pointed at another email',
      refuses('UPDATE registration_invites SET used_at=? WHERE id=?', nowIso, inviteId)
        && refuses("UPDATE registration_invites SET used_email='thief@x.net' WHERE id=?", inviteId));
    ok('trigger: a spent invite cannot be tied to a second account',
      refuses('UPDATE registration_invites SET used_by=1 WHERE id=?', inviteId));
    ok('trigger: a revoked or expired invite cannot be spent, whoever writes',
      refuses("UPDATE registration_invites SET used_at=?, used_email='x@x.net' WHERE id=?", nowIso, revokedInvite.json?.invite?.id)
        && refuses("UPDATE registration_invites SET used_at=?, used_email='x@x.net' WHERE id=?", nowIso, expiringInvite.json?.invite?.id));
    ok('trigger: a `user` row cannot be inserted without a spent invite for its email',
      refuses("INSERT INTO users (email, password_hash, role) VALUES ('direct@x.net', 'x', 'user')")
        && refuses("INSERT INTO users (email, password_hash) VALUES ('default-role@x.net', 'x')")
        && !db.prepare("SELECT 1 FROM users WHERE email IN ('direct@x.net', 'default-role@x.net')").get());
    ok('trigger: an invite spent for one email does not admit another',
      (() => {
        db.prepare("UPDATE registration_invites SET used_at=?, used_email='named@x.net' WHERE id=?").run(nowIso, namedInvite.json?.invite?.id);
        return refuses("INSERT INTO users (email, password_hash, role) VALUES ('other@x.net', 'x', 'user')");
      })());
  }

  db.close();
} catch (e) {
  fail++;
  console.error('unhandled:', e);
}
done();
