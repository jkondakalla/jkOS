'use strict'
// Database layer: opens the SQLite handle, runs migrations + seeds (on require,
// once, exactly as the old monolith did at startup), and exposes the tiny
// run/all/get helpers plus the cached app-origin list used for CORS + redirect
// validation.

const Database = require('better-sqlite3')
const { registrySeed } = require('@jkos/suite-manifest')
const { grantableScopes, WRITE_LADDER } = require('@jkos/suite-manifest/scopes')
const { DB_PATH, ADMIN_SEED_EMAIL, ADMIN_SEED_PASSWORD, GUEST_PASSWORD } = require('./config')
const { hashPasswordSync, verifyPasswordSync } = require('./password')
/* ⭐ ONE WIRE-TIMESTAMP FORMAT (XC-1). jkAuth was the app the `wire-time` probe never
   scanned, and it held BOTH: every `created_at`/`updated_at` defaulted to SQLite's
   whole-second `datetime('now')` while migration 017's three session timestamps were
   written as millisecond ISO from JS. The two sort against each other incorrectly as
   strings (`' ' < 'T'`), and 017's own comment asserts they are "never string-compared
   in SQL" — which `sessionFamilies` then did, and which the OTP expiry did with a
   security consequence. One format, written the same way everywhere. */
const { SQL_NOW, sqlConvert } = require('@jkos/weave/server')
const { sealSecret, sealingEnabled } = require('./secretbox')

const db = new Database(DB_PATH)
db.pragma('journal_mode = WAL')
db.pragma('foreign_keys = ON')

const run = (sql, p = []) => db.prepare(sql).run(...p)
const all = (sql, p = []) => db.prepare(sql).all(...p)
const get = (sql, p = []) => db.prepare(sql).get(...p)

/** The largest serialized widget def the registry stores, in characters — the widget
 *  vocabulary's own limit (@jkos/widgets LIMITS), so the validator, the publish route
 *  (413) and migration 023's trigger hold one number. */
const { WIDGET_DEF_MAX } = require('@jkos/widgets').LIMITS

// Idempotent column-add: ALTER only when the column is absent. Lets each
// migration self-heal a DB that recorded its marker without the column (the
// symptom of an earlier ordering bug) and is a no-op once present.
function addColumn(table, column, decl) {
  const exists = all(`PRAGMA table_info(${table})`).some(c => c.name === column)
  if (!exists) run(`ALTER TABLE ${table} ADD COLUMN ${column} ${decl}`)
}

// Ordered migration list. Each [id, fn] runs once (recorded in `migrations`) and
// in array order — later entries ALTER tables earlier ones create, so do NOT
// reorder. The bodies are written to be safe to re-run (CREATE IF NOT EXISTS /
// addColumn), so a half-applied DB heals on next boot.
const MIGRATIONS = [
  // users.google_id is retained-but-dead as of the 2026-08 reset (Stage C1): Google
  // OAuth is gone and nothing reads or writes the column, but it is UNIQUE, and
  // dropping a UNIQUE column in SQLite means rebuilding the table — so it stays.
  ['001_init', () => {
    run(`CREATE TABLE IF NOT EXISTS users (
      id            INTEGER PRIMARY KEY AUTOINCREMENT,
      email         TEXT UNIQUE NOT NULL,
      name          TEXT,
      avatar_url    TEXT,
      password_hash TEXT,
      google_id     TEXT UNIQUE,
      role          TEXT NOT NULL DEFAULT 'user',
      created_at    TEXT NOT NULL DEFAULT (${SQL_NOW}),
      last_login    TEXT
    )`)
    run(`CREATE TABLE IF NOT EXISTS sessions (
      id          INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      token_hash  TEXT NOT NULL,
      app_id      TEXT,
      expires_at  TEXT NOT NULL,
      created_at  TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run(`CREATE TABLE IF NOT EXISTS app_registry (
      id            TEXT PRIMARY KEY,
      name          TEXT NOT NULL,
      origin        TEXT NOT NULL,
      icon_url      TEXT,
      allowed_roles TEXT NOT NULL DEFAULT 'user,admin'
    )`)
    run(`CREATE INDEX IF NOT EXISTS idx_sessions_token ON sessions(token_hash)`)
    run(`CREATE INDEX IF NOT EXISTS idx_sessions_user  ON sessions(user_id)`)
  }],

  // Cross-app preferences blob on the user row.
  ['002_user_preferences', () => addColumn('users', 'preferences', "TEXT NOT NULL DEFAULT '{}'")],

  // Whether a session was created with "Remember me" — the refresh endpoint
  // re-issues persistent cookies only when this is set.
  ['003_remember_me', () => addColumn('sessions', 'remember_me', 'INTEGER NOT NULL DEFAULT 0')],

  // Refresh-token rotation lineage (S2/S9): family_id groups every rotation of
  // one login; rotated_at marks a token as consumed so re-presenting it is
  // detectable as reuse (→ revoke the whole family).
  ['004_session_family', () => {
    addColumn('sessions', 'family_id', 'TEXT')
    addColumn('sessions', 'rotated_at', 'TEXT')
    run(`CREATE INDEX IF NOT EXISTS idx_sessions_family ON sessions(family_id)`)
  }],

  // Audit trail (S5): durable record of auth events for review + abuse detection.
  ['005_auth_events', () => {
    run(`CREATE TABLE IF NOT EXISTS auth_events (
      id         INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id    INTEGER,
      type       TEXT NOT NULL,
      ip         TEXT,
      ua         TEXT,
      meta       TEXT,
      created_at TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run(`CREATE INDEX IF NOT EXISTS idx_auth_events_user ON auth_events(user_id)`)
    run(`CREATE INDEX IF NOT EXISTS idx_auth_events_time ON auth_events(created_at)`)
  }],

  // Password hashing scheme marker (U1/S3). NULL = legacy bcrypt-on-raw-password;
  // 'sha256-bcrypt' = the current SHA-256-prehash→bcrypt scheme. Legacy rows are
  // rehashed on next successful login.
  ['006_password_hashing', () => addColumn('users', 'hash_algo', 'TEXT')],

  // Per-account login throttle (S6): failed_attempts drives an exponential
  // backoff; lockout_until is the soft "no attempt before" timestamp. No hard
  // lock — backoff is capped — so a known victim can't be DoS'd out of their
  // account.
  ['007_account_lockout', () => {
    addColumn('users', 'failed_attempts', 'INTEGER NOT NULL DEFAULT 0')
    addColumn('users', 'lockout_until', 'TEXT')
  }],

  // Two-factor (U6): a TOTP shared secret (set at setup, only trusted once a
  // first code verifies → totp_enabled), and an email-OTP opt-in flag.
  ['008_two_factor', () => {
    addColumn('users', 'totp_secret', 'TEXT')
    addColumn('users', 'totp_enabled', 'INTEGER NOT NULL DEFAULT 0')
    addColumn('users', 'email_2fa_enabled', 'INTEGER NOT NULL DEFAULT 0')
  }],

  // Single-use TOTP recovery codes (U6). Stored as SHA-256 hashes; consumed by
  // stamping used_at.
  ['009_recovery_codes', () => {
    run(`CREATE TABLE IF NOT EXISTS recovery_codes (
      id         INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      code_hash  TEXT NOT NULL,
      used_at    TEXT,
      created_at TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run(`CREATE INDEX IF NOT EXISTS idx_recovery_codes_user ON recovery_codes(user_id)`)
  }],

  // Short-lived email one-time passcodes (U6). Stored hashed; expire fast and are
  // consumed by stamping used_at. purpose lets the same table serve login 2FA and
  // any future flows (e.g. email verification).
  ['010_email_otp', () => {
    run(`CREATE TABLE IF NOT EXISTS auth_otp (
      id         INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      code_hash  TEXT NOT NULL,
      purpose    TEXT NOT NULL DEFAULT 'login',
      expires_at TEXT NOT NULL,
      used_at    TEXT,
      created_at TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run(`CREATE INDEX IF NOT EXISTS idx_auth_otp_user ON auth_otp(user_id)`)
  }],

  // Suite-wide widget registry (ORDECK v3 workshop). Admins publish declarative
  // widget definitions here; every HUD reads them and can place them. `def` is the
  // full WidgetDef JSON; id/label are denormalized for listing/ordering.
  ['011_widget_registry', () => {
    run(`CREATE TABLE IF NOT EXISTS widget_registry (
      id          TEXT PRIMARY KEY,
      label       TEXT NOT NULL,
      def         TEXT NOT NULL,
      created_by  INTEGER,
      created_at  TEXT NOT NULL DEFAULT (${SQL_NOW}),
      updated_at  TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
  }],

  // Suite fabric (Weave): integration metadata on the app directory so the
  // portal's manifest can hydrate from the registry as the single source of
  // truth — where each app's edge-proxied API lives (api_base), how to probe it
  // (health_path), where its capability declaration is (capabilities_path), and
  // whether it's gated by the suite-wide AI kill switch (ai). Backfilled for the
  // seeded apps because seedAppRegistry only inserts MISSING rows — existing rows
  // would otherwise keep NULL metadata.
  ['012_app_registry_weave', () => {
    addColumn('app_registry', 'api_base', 'TEXT')
    addColumn('app_registry', 'health_path', 'TEXT')
    addColumn('app_registry', 'capabilities_path', 'TEXT')
    addColumn('app_registry', 'ai', 'INTEGER NOT NULL DEFAULT 0')
    const meta = {
      beigeboard: { api_base: '/api/bb',    health_path: '/health/bb',      capabilities_path: '/api/bb/capabilities', ai: 0 },
      sylibos:    { api_base: '/api/sylib', health_path: '/health/sylibos', capabilities_path: null,                   ai: 0 },
      auth:       { api_base: null,         health_path: '/health/auth',    capabilities_path: null,                   ai: 0 },
    }
    for (const [id, m] of Object.entries(meta)) {
      run('UPDATE app_registry SET api_base=?, health_path=?, capabilities_path=?, ai=? WHERE id=?',
        [m.api_base, m.health_path, m.capabilities_path, m.ai, id])
    }
  }],

  // Suite fabric (Weave) READ contract: where each app's dataset declaration lives
  // (datasets_path) — the read-side twin of capabilities_path, so the portal's
  // manifest hydrates DatasetDoc discovery from the registry too. Backfilled for the
  // apps that publish one (BeigeBoard); the rest stay NULL (no readable datasets).
  ['013_app_registry_datasets', () => {
    addColumn('app_registry', 'datasets_path', 'TEXT')
    run("UPDATE app_registry SET datasets_path='/api/bb/datasets' WHERE id='beigeboard'")
  }],

  // Edge-slug canonicalization (ToDo A1): BeigeBoard's edge token is now its id
  // (`/api/beigeboard`) instead of the old `bb` slug, derived from @jkos/suite-manifest.
  // seedAppRegistry only INSERTS missing rows, so existing DBs (seeded with the /api/bb
  // paths by migrations 012/013) need an in-place update to the canonical values.
  ['014_canonical_beigeboard_edge', () => {
    const bb = registrySeed().find((r) => r.id === 'beigeboard')
    run('UPDATE app_registry SET api_base=?, health_path=?, capabilities_path=?, datasets_path=? WHERE id=?',
      [bb.api_base, bb.health_path, bb.capabilities_path, bb.datasets_path, 'beigeboard'])
  }],

  // Multi-user readiness (ARCH-7):
  //  (7.1) Role-scoped published widgets — a published widget def can restrict which
  //  roles may SEE it. NULL / '' means "all roles" (the default, so every existing
  //  published widget stays visible to everyone). A comma list ('admin' or
  //  'user,admin') is intersected with the requester's role at GET /auth/widgets.
  //  (7.2) Optimistic-lock version for the preferences blob — bumped on every prefs
  //  write so two tabs editing different slices (theme vs HUD layout) can't silently
  //  clobber each other: a stale writer 409s and re-applies onto the fresh blob.
  ['016_multiuser_readiness', () => {
    addColumn('widget_registry', 'allowed_roles', 'TEXT')
    addColumn('users', 'prefs_version', 'INTEGER NOT NULL DEFAULT 0')
  }],

  // Session lifecycle (the C2 rework — JK-A2/A3/A5/A10). Sessions become rows
  // with a full, auditable lifecycle instead of disappearing evidence:
  //   family_created_at  when the FAMILY was first minted — rotation copies it
  //                      forward, so the absolute session cap has a clock to
  //                      measure against (previously inexpressible: nothing
  //                      recorded when a login began, only when it last rotated).
  //   last_used_at       stamped on mint and every rotation → a "your devices"
  //                      view and dormant-session detection.
  //   revoked_at/_reason logout and reuse-burn now TOMBSTONE ('logout' /
  //                      'reuse' / 'absolute_timeout') instead of DELETE-ing the
  //                      rows — revocation used to destroy the very evidence an
  //                      incident review needs. Tombstones are pruned after
  //                      SESSION_TOMBSTONE_MS.
  // The three new timestamps are millisecond ISO-8601 and only ever compared in
  // JS (parseTs) — never string-compared in SQL against datetime('now'), whose
  // space-separated format mis-sorts against ISO's 'T' on the final day.
  // Backfill: existing families get family_created_at from their oldest row.
  ['017_session_lifecycle', () => {
    addColumn('sessions', 'family_created_at', 'TEXT')
    addColumn('sessions', 'last_used_at', 'TEXT')
    addColumn('sessions', 'revoked_at', 'TEXT')
    addColumn('sessions', 'revoked_reason', 'TEXT')
    run(`UPDATE sessions SET family_created_at = COALESCE(
           (SELECT MIN(s2.created_at) FROM sessions s2 WHERE s2.family_id = sessions.family_id),
           created_at)
         WHERE family_created_at IS NULL`)
    run('CREATE INDEX IF NOT EXISTS idx_sessions_last_used ON sessions(user_id, last_used_at)')
  }],

  // Email verification (JK-A12) + TOTP replay protection (JK-A19).
  //
  // `email_verified` exists because EMAIL IS THE 2FA DELIVERY CHANNEL: without
  // it, email-OTP second factors were being sent to an address nobody had ever
  // proved they control. Login is deliberately NOT blocked on it — this is a
  // homelab SSO and locking the owner out of his own suite over an unsent mail
  // would be a worse failure — but ENABLING email 2FA is, which is the actual
  // finding.
  //
  // Backfill: an account that already has email 2FA on has demonstrably received
  // mail at that address, so it is grandfathered rather than being switched off
  // under its owner. Everyone else starts at 0.
  //
  // `totp_last_counter` closes JK-A19: a TOTP code was replayable anywhere in
  // its ±1-step window (~90 s), so an observed code stayed valid. Storing the
  // last accepted step and refusing anything <= it makes each code single-use.
  ['018_email_verification_and_totp_replay', () => {
    addColumn('users', 'email_verified', 'INTEGER NOT NULL DEFAULT 0')
    addColumn('users', 'totp_last_counter', 'INTEGER')
    run('UPDATE users SET email_verified=1 WHERE email_2fa_enabled=1')
  }],

  // The third integration path (activity_path) — what an app remembers the user
  // having DONE, alongside what it can be told to do (capabilities_path) and what
  // it can be read for (datasets_path). XC-2 / D6.
  //
  // Backfilled from @jkos/suite-manifest rather than from literals, unlike
  // migrations 012–014 which predate that single source. A literal here would be a
  // fourth place the same path is spelled, which is the whole finding those three
  // migrations exist to have cleaned up.
  ['019_app_registry_activity', () => {
    addColumn('app_registry', 'activity_path', 'TEXT')
    for (const app of registrySeed()) {
      run('UPDATE app_registry SET activity_path=? WHERE id=?', [app.activity_path, app.id])
    }
  }],

  /* 020 — ONE WIRE FORMAT INSIDE jkAuth (XC-1, the half the probe never saw).
   *
   * ⚠️ THE DEFECT THIS REPAIRS WAS LIVE AND SECURITY-RELEVANT. `auth_otp.expires_at`
   * is written from JS as millisecond ISO; `verifyEmailOtp` compared it against
   * SQLite's `datetime('now')`, which renders the space-separated whole-second form.
   * `' ' (0x20) < 'T' (0x54)`, so for two instants inside the same UTC DAY the ISO
   * value always compared GREATER: a 10-minute email passcode stayed verifiable until
   * UTC midnight. That covers login 2FA, password reset and email verification.
   * The comparison is fixed in twofactor.js; this converts the stored VALUES so the
   * two eras of rows sort against each other correctly.
   *
   * Also repairs `sessions.family_created_at`, which migration 017 backfilled from
   * `MIN(created_at)` — legacy format — while every family minted since carries ISO.
   * `sessionFamilies` MIN/MAXes and ORDER BYs those columns as strings, which 017's
   * own comment says never happens.
   *
   * ⚠️ COALESCE, never a bare assignment. `strftime` returns NULL for a value it
   * cannot parse ('' and junk both), and most of these columns are NOT NULL — so an
   * unparseable row must be LEFT AS IT IS rather than nulled or made to fail the
   * constraint. Converting is idempotent (re-formatting a canonical value yields the
   * same string), so a re-run is a no-op. */
  ['020_one_wire_format', () => {
    const conv = (table, ...cols) => {
      const sets = cols.map((c) => `${c} = COALESCE(${sqlConvert(c)}, ${c})`).join(', ');
      run(`UPDATE ${table} SET ${sets}`);
    };
    conv('users', 'created_at', 'last_login');
    conv('sessions', 'created_at', 'family_created_at', 'last_used_at', 'rotated_at', 'revoked_at', 'expires_at');
    conv('auth_events', 'created_at');
    conv('recovery_codes', 'created_at', 'used_at');
    conv('auth_otp', 'created_at', 'used_at', 'expires_at');
    conv('widget_registry', 'created_at', 'updated_at');
  }],

  /* 021, 022 — RETIRED APPS, deleted by id. Dropping an app from @jkos/suite-manifest
   * only stops a FRESH database seeding it: `seedAppRegistry` never deletes, and
   * `roleClaims()` mints every token's `aud`/`scope` from app_registry (the CORS origin
   * list derives from it too), so a deployed row would keep a dead app in every token
   * and its origin credentialed. Nothing references app_registry(id) by foreign key. */
  ['021_retire_sylibos', () => {
    run("DELETE FROM app_registry WHERE id = 'sylibos'")
  }],
  ['022_retire_papyros', () => {
    run("DELETE FROM app_registry WHERE id = 'papyros'")
  }],

  /* 023 — THE REGISTRY REFUSES A DEF IT COULD NOT SERVE. The publish route stored
   * `JSON.stringify(def).slice(0, 20000)`: an oversized def became invalid JSON, the
   * POST still answered ok, and GET /auth/widgets' parse-guard dropped the row
   * without a word. The route now refuses it (413), and the rule lives HERE too so
   * no other writer (an import, a hand fix, the next route) can store a row the
   * reader will throw away: valid JSON, an object, carrying the row's own id (GET
   * keys the HUD by def.id and DELETE by row id — a mismatch is an undeletable
   * widget), and within WIDGET_DEF_MAX. The limit is baked into the trigger at
   * migration time; changing the constant needs a migration that re-creates both
   * (multiuser.mjs asserts the live trigger and the constant agree). */
  ['023_widget_def_integrity', () => {
    const guard = `WHEN NOT json_valid(NEW.def)
                     OR json_type(NEW.def) IS NOT 'object'
                     OR json_extract(NEW.def, '$.id') IS NOT NEW.id
                     OR length(NEW.def) > ${WIDGET_DEF_MAX}
                   BEGIN SELECT RAISE(ABORT, 'widget_registry.def must be a JSON object carrying its row id, at most ${WIDGET_DEF_MAX} characters'); END`
    run('DROP TRIGGER IF EXISTS widget_registry_def_insert')
    run('DROP TRIGGER IF EXISTS widget_registry_def_update')
    run(`CREATE TRIGGER widget_registry_def_insert BEFORE INSERT ON widget_registry FOR EACH ROW ${guard}`)
    run(`CREATE TRIGGER widget_registry_def_update BEFORE UPDATE ON widget_registry FOR EACH ROW ${guard}`)
  }],

  /* 024 — NATIVE SIGN-IN (routes/native.js). Two things, both held here rather than in a
   * route so no other writer can undo them:
   *
   *   sessions.client_id — NULL for a browser session (its refresh token travels as a
   *   cookie), the app's client id for a native one (its refresh token travels in a JSON
   *   body). The two transports never accept each other's tokens: the cookie paths in
   *   tokens.js claim only `client_id IS NULL`, the native path only `client_id = ?`. The
   *   trigger makes the binding permanent: a row's transport cannot be rewritten, so a
   *   later "helpful" UPDATE can't turn a phone's refresh token into a cookie.
   *
   *   native_auth_codes — one row per authorization code, stored as a sha256 (like every
   *   refresh token), single-use. `used_at` may go NULL → a value once and never change
   *   again; `family_id` is the session the code minted, so a code presented twice can
   *   burn what its first redemption produced (RFC 6749 §4.1.2). The PKCE challenge is
   *   exactly an S256 one (43 base64url characters): a `plain` challenge, or none, cannot
   *   be stored at all, whichever writer tries. */
  ['024_native_sign_in', () => {
    addColumn('sessions', 'client_id', 'TEXT')
    run(`CREATE TABLE IF NOT EXISTS native_auth_codes (
      code_hash      TEXT PRIMARY KEY,
      user_id        INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      client_id      TEXT NOT NULL,
      redirect_uri   TEXT NOT NULL,
      code_challenge TEXT NOT NULL CHECK (length(code_challenge) = 43
                                          AND code_challenge NOT GLOB '*[^A-Za-z0-9_-]*'),
      expires_at     TEXT NOT NULL,
      used_at        TEXT,
      family_id      TEXT,
      created_at     TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run('DROP TRIGGER IF EXISTS sessions_client_id_fixed')
    run(`CREATE TRIGGER sessions_client_id_fixed BEFORE UPDATE OF client_id ON sessions FOR EACH ROW
         WHEN OLD.client_id IS NOT NEW.client_id
         BEGIN SELECT RAISE(ABORT, 'sessions.client_id is fixed at creation: a session never changes transport'); END`)
    run('DROP TRIGGER IF EXISTS native_auth_codes_single_use')
    run(`CREATE TRIGGER native_auth_codes_single_use BEFORE UPDATE OF used_at ON native_auth_codes FOR EACH ROW
         WHEN OLD.used_at IS NOT NULL
         BEGIN SELECT RAISE(ABORT, 'native_auth_codes.used_at is set once: a code is redeemed at most once'); END`)
    run('CREATE INDEX IF NOT EXISTS idx_native_codes_expiry ON native_auth_codes(expires_at)')
  }],

  /* 025 — REGISTRATION BY INVITATION (src/invites.js). POST /auth/register used to create a
   * `user` account for anyone who could reach it, and a `user` token's `aud` covers
   * BeigeBoard and KourOS. An account is now created by spending an invite an admin minted.
   * The rule is held here, so no other writer (a later sign-up route, an import, a hand
   * fix) can create an account around it:
   *
   *   registration_invites — one row per invite. The code is stored only as a sha256 (like
   *   every refresh token and native code), so the table can't be read back into a working
   *   link. `used_at` and `used_email` are set once, together, and only while the invite is
   *   live (unexpired, unrevoked); `used_by` is set once, to the account it made.
   *
   *   users — a row that is neither `admin` nor `guest` can be inserted only while an invite
   *   stands spent for exactly its email and not yet tied to an account. The route spends
   *   the invite, inserts the row and ties them together in one transaction. The first-user
   *   bootstrap and ADMIN_SEED_EMAIL insert `admin` rows and the guest seed a `guest` row;
   *   neither is an invitation, and neither is reachable from a request once a real user
   *   exists.
   *
   * Timestamps here are millisecond ISO on both sides (JS `toISOString` and SQL_NOW), so
   * the trigger's string comparison is a comparison of instants (migration 020). */
  ['025_registration_invites', () => {
    run(`CREATE TABLE IF NOT EXISTS registration_invites (
      id          INTEGER PRIMARY KEY AUTOINCREMENT,
      code_hash   TEXT NOT NULL UNIQUE,
      created_by  INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      note        TEXT,
      expires_at  TEXT NOT NULL,
      revoked_at  TEXT,
      used_at     TEXT,
      used_email  TEXT,
      used_by     INTEGER,
      created_at  TEXT NOT NULL DEFAULT (${SQL_NOW})
    )`)
    run('DROP TRIGGER IF EXISTS registration_invites_single_use')
    run(`CREATE TRIGGER registration_invites_single_use BEFORE UPDATE OF used_at, used_email ON registration_invites FOR EACH ROW
         WHEN OLD.used_at IS NOT NULL
         BEGIN SELECT RAISE(ABORT, 'registration_invites: an invite is spent at most once'); END`)
    run('DROP TRIGGER IF EXISTS registration_invites_live_only')
    run(`CREATE TRIGGER registration_invites_live_only BEFORE UPDATE OF used_at ON registration_invites FOR EACH ROW
         WHEN NEW.used_at IS NOT NULL
              AND (OLD.revoked_at IS NOT NULL OR OLD.expires_at <= NEW.used_at OR NEW.used_email IS NULL)
         BEGIN SELECT RAISE(ABORT, 'registration_invites: only a live invite can be spent, and for a named email'); END`)
    run('DROP TRIGGER IF EXISTS registration_invites_used_by_once')
    run(`CREATE TRIGGER registration_invites_used_by_once BEFORE UPDATE OF used_by ON registration_invites FOR EACH ROW
         WHEN OLD.used_by IS NOT NULL OR OLD.used_at IS NULL
         BEGIN SELECT RAISE(ABORT, 'registration_invites.used_by is set once, on a spent invite'); END`)
    run('DROP TRIGGER IF EXISTS users_by_invitation')
    run(`CREATE TRIGGER users_by_invitation BEFORE INSERT ON users FOR EACH ROW
         WHEN NEW.role NOT IN ('admin', 'guest')
              AND NOT EXISTS (SELECT 1 FROM registration_invites
                               WHERE used_email = NEW.email AND used_at IS NOT NULL AND used_by IS NULL)
         BEGIN SELECT RAISE(ABORT, 'users: an account is created only by spending an invite'); END`)
    run('CREATE INDEX IF NOT EXISTS idx_invites_used_email ON registration_invites(used_email)')
  }],

  /* 026 — THE AI SWITCH MOVES from `preferences.lazuros` to `preferences.ai`, and an "off"
   * moves with it. The new key defaults to ON, so without this a deploy turns AI back on for
   * everyone who had turned it off. Only an explicit `false` is carried: ON is the default,
   * and an answer already given under the new key wins. The old key stays, so rolling back
   * finds it. CASE, not AND: SQLite doesn't promise to test json_valid first, and json_type
   * throws on a blob that isn't JSON. */
  ['026_ai_switch_moves', () => {
    run(`UPDATE users
            SET preferences = json_set(preferences, '$.ai', json('{"enabled":false}')),
                prefs_version = prefs_version + 1
          WHERE CASE WHEN json_valid(preferences)
                     THEN json_type(preferences, '$.lazuros.enabled') IS 'false'
                          AND json_type(preferences, '$.ai') IS NULL
                     ELSE 0 END`)
  }],
]

function runMigrations() {
  run(`CREATE TABLE IF NOT EXISTS migrations (id TEXT PRIMARY KEY)`)
  const applied = id => !!get('SELECT 1 FROM migrations WHERE id=?', [id])
  for (const [id, fn] of MIGRATIONS) {
    if (applied(id)) continue
    fn()
    run('INSERT INTO migrations VALUES (?)', [id])
  }
}

// Append an audit event. Never throws into the request path — auditing must not
// be able to fail a login/refresh. (S5)
// Truncate to fit the column while STAYING VALID JSON (JK-A16). The old
// `JSON.stringify(meta).slice(0, 500)` cut mid-string and produced a record no
// reader can parse — an audit trail whose entries are unreadable is not an audit
// trail. Over-long meta is replaced by a marker object plus a clipped head, so
// the row still parses and still says what it lost.
const META_MAX = 500
function packMeta(meta) {
  if (!meta) return null
  const full = JSON.stringify(meta)
  if (full.length <= META_MAX) return full
  return JSON.stringify({ truncated: true, head: full.slice(0, META_MAX - 40) })
}

function logEvent(type, userId, req, meta) {
  try {
    // `req.ip` only (JK-A9). The old `|| req.headers['x-forwarded-for']` fallback
    // never fired — req.ip always resolves while the socket is live — and reading
    // the raw header would have been the spoofable path. An audit record with a
    // missing IP is honest; one with a silently substituted value is not.
    const ip = req?.ip ?? null
    const ua = (req?.headers?.['user-agent'] || '').slice(0, 300) || null
    run(`INSERT INTO auth_events (user_id, type, ip, ua, meta, created_at) VALUES (?,?,?,?,?,${SQL_NOW})`,
      [userId ?? null, String(type).slice(0, 64), ip, ua, packMeta(meta)])
  } catch (e) {
    console.error('[audit]', e.message)
  }
}

function seedAdmin() {
  if (!ADMIN_SEED_EMAIL || !ADMIN_SEED_PASSWORD) return
  const email = ADMIN_SEED_EMAIL.toLowerCase()
  if (get('SELECT 1 FROM users WHERE email=?', [email])) return
  const { hash, algo } = hashPasswordSync(ADMIN_SEED_PASSWORD)
  run(`INSERT INTO users (email, name, password_hash, hash_algo, role, created_at) VALUES (?,?,?,?,?,${SQL_NOW})`,
    [email, email.split('@')[0], hash, algo, 'admin'])
  console.log('[boot] admin seeded:', email)
}

function seedGuest() {
  if (!GUEST_PASSWORD) return
  const existing = get("SELECT * FROM users WHERE email='guest@jkos.net'")
  if (existing) {
    // The env var is the source of the guest credential, and POST /auth/guest
    // actually verifies it now (JK-A1) — so a rotated GUEST_PASSWORD must reach
    // the stored hash, or the operator changes the variable and nothing changes.
    if (!verifyPasswordSync(GUEST_PASSWORD, existing.password_hash, existing.hash_algo)) {
      const { hash, algo } = hashPasswordSync(GUEST_PASSWORD)
      run('UPDATE users SET password_hash=?, hash_algo=? WHERE id=?', [hash, algo, existing.id])
      console.log('[boot] guest password re-synced from GUEST_PASSWORD')
    }
    return
  }
  const { hash, algo } = hashPasswordSync(GUEST_PASSWORD)
  run(`INSERT INTO users (email, name, password_hash, hash_algo, role, created_at) VALUES (?,?,?,?,?,${SQL_NOW})`,
    ['guest@jkos.net', 'Guest', hash, algo, 'guest'])
  console.log('[boot] guest user seeded')
}

// JK-A4, the upgrade half: when the envelope key is configured, sweep any
// legacy PLAINTEXT TOTP secrets into sealed form. One-shot per row (a sealed
// row never matches the filter again); with no key, say loudly that plaintext
// secrets exist rather than silently leaving them.
function sealPlaintextTotpSecrets() {
  const rows = all("SELECT id, totp_secret FROM users WHERE totp_secret IS NOT NULL AND totp_secret NOT LIKE 'enc:%'")
  if (rows.length === 0) return
  if (!sealingEnabled()) {
    console.warn(`[boot] ${rows.length} TOTP secret(s) are stored in PLAINTEXT and JKOS_2FA_ENC_KEY is not set — set it to seal them (JK-A4)`)
    return
  }
  for (const r of rows) run('UPDATE users SET totp_secret=? WHERE id=?', [sealSecret(r.totp_secret), r.id])
  console.log(`[boot] sealed ${rows.length} plaintext TOTP secret(s) (JK-A4)`)
}

function seedAppRegistry() {
  // Integration metadata (api_base/health_path/capabilities_path/datasets_path/
  // activity_path/ai) DERIVES from the single source (@jkos/suite-manifest) — the
  // same APPS table the Weave manifest and nginx peer config build from (ToDo A2).
  // A missing row is inserted; an existing row's metadata is re-derived on every boot,
  // so a path that moves in the manifest needs no migration here. Its name, origin and
  // allowed_roles are left as they are: they decide who reaches what, and this must not
  // undo a change made to them. Edit an app in @jkos/suite-manifest, not here.
  const defaults = registrySeed()
  for (const app of defaults) {
    if (!get('SELECT 1 FROM app_registry WHERE id=?', [app.id])) {
      run(`INSERT INTO app_registry (id, name, origin, icon_url, allowed_roles, api_base, health_path, capabilities_path, datasets_path, activity_path, ai)
           VALUES (?,?,?,?,?,?,?,?,?,?,?)`,
        [app.id, app.name, app.origin, app.icon_url, app.allowed_roles, app.api_base, app.health_path, app.capabilities_path, app.datasets_path, app.activity_path, app.ai])
    } else {
      run('UPDATE app_registry SET api_base=?, health_path=?, capabilities_path=?, datasets_path=?, activity_path=?, ai=? WHERE id=?',
        [app.api_base, app.health_path, app.capabilities_path, app.datasets_path, app.activity_path, app.ai, app.id])
    }
  }
}

// In-memory cache of app origins loaded at startup — app_registry only changes
// via seedAppRegistry (at boot) or direct DB edits (which require a restart).
let _cachedAppOrigins = null
function getAppOrigins() {
  if (!_cachedAppOrigins) {
    _cachedAppOrigins = all('SELECT origin FROM app_registry').map(r => r.origin)
  }
  return _cachedAppOrigins
}

// origin → app id, cached. Used to stamp an access token's `azp` (provenance:
// which app the session was minted through) from the login redirect / request
// origin. Same restart-to-refresh contract as getAppOrigins.
let _cachedOriginToId = null
function appIdForOrigin(origin) {
  if (!origin) return null
  if (!_cachedOriginToId) {
    _cachedOriginToId = new Map(all('SELECT id, origin FROM app_registry').map(r => [r.origin, r.id]))
  }
  return _cachedOriginToId.get(origin) || null
}

// Registry-derived token claims for a role, cached per role. `aud` is the set of
// app ids the role may access (allowed_roles ⊇ role) — each app verifies its own
// id ∈ aud, giving real audience enforcement without breaking the single shared
// SSO cookie. `scope` is the named-scope grant for the same set, and it is DERIVED
// FROM WHAT EACH APP'S CAPABILITY DOC DECLARES (D1): <app>:read for every reachable
// app, the write ladder only where the app declares a write, <app>:admin only where
// it declares an admin surface, plus the suite-wide suite:admin. Capabilities declare
// required scopes and the resource app checks token.scope ⊇ required. Cached because
// app_registry only changes on restart (same contract as the other caches above).
//
// ⚠️ D1 (2026-09-16). This used to mint the whole ladder — read, write, create,
// update, delete, admin — for EVERY app the role could reach, including apps that
// declare no writes and no admin surface at all (ordeck, staging, auth, jkdeploy). No
// route checked those names, which is exactly the problem: a grant nothing declares is
// authority waiting for the first route that trusts the name. jkAuth has no peer
// source in its image and never fetched `capabilities_path`, so the declarations
// reach it as a GENERATED file in @jkos/suite-manifest (scopes.generated.js, held
// fresh by `pnpm check:scopes`). A new scope is therefore a jkAuth redeploy — the
// cost Jag accepted when choosing this over a boot-time fetch.
const _cachedRoleClaims = new Map()
function roleClaims(role) {
  if (_cachedRoleClaims.has(role)) return _cachedRoleClaims.get(role)
  const aud = []
  const scope = []
  for (const r of all('SELECT id, allowed_roles FROM app_registry')) {
    const roles = String(r.allowed_roles || '').split(',').map(s => s.trim())
    if (!roles.includes(role)) continue
    aud.push(r.id)
    const grantable = grantableScopes(r.id)
    scope.push(`${r.id}:read`)
    if (role !== 'guest') {
      // The write grant is a LADDER (C4 / WV-4): `write` is the superset, retained so
      // every token and service client configured before the ladder keeps working,
      // and `create`/`update`/`delete` are each grantable alone — so a service client
      // can hold `beigeboard:create` and be held to exactly that by the write gate.
      // A logged-in HUMAN still gets the whole ladder for an app that declares
      // writes: least privilege is not "the owner may not delete his own tasks".
      for (const verb of ['write', ...WRITE_LADDER]) {
        if (grantable.includes(`${r.id}:${verb}`)) scope.push(`${r.id}:${verb}`)
      }
    }
    if (role === 'admin' && grantable.includes(`${r.id}:admin`)) scope.push(`${r.id}:admin`)
  }
  if (role === 'admin') scope.push('suite:admin')
  const claims = { aud, scope }
  _cachedRoleClaims.set(role, claims)
  return claims
}

/** Drop every app_registry-derived cache (JK-A18).
 *
 * `_cachedAppOrigins`, `_cachedOriginToId` and `_cachedRoleClaims` are all
 * process-lifetime and were documented as restart-to-refresh. That is CONSISTENT
 * today only because nothing mutates app_registry at runtime — the moment
 * registry CRUD lands (or a migration edits a row after boot), a stale cache is
 * a correctness bug in the CORS allow-list and in minted token claims, i.e. in
 * two security surfaces. The invalidator exists now so the caches are safe by
 * construction rather than by nobody having written the feature yet; call it
 * from any writer.
 */
function invalidateRegistryCaches() {
  _cachedAppOrigins = null
  _cachedOriginToId = null
  _cachedRoleClaims.clear()
}

runMigrations()
seedAdmin()
seedGuest()
seedAppRegistry()
sealPlaintextTotpSecrets()

module.exports = {
  db, run, all, get, getAppOrigins, appIdForOrigin, roleClaims, logEvent,
  invalidateRegistryCaches, WIDGET_DEF_MAX,
}
