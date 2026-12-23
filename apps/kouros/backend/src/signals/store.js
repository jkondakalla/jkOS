'use strict';
// signals/store.js — what KourOS remembers about HOW someone listens: what they skipped and
// finished, which suggestions they picked, what they searched for, and what went wrong.
//
// `history` says what was played. It cannot say a skip from a pause (both are "not completed"),
// which suggestion a play came from, or that a page failed. This ledger does, and it feeds the
// taste model (discover/taste.js).
//
// The rules are in the DATABASE, so no route can forget them:
//   · recording off → the insert is ignored (signals_respect_switch)
//   · a row is never rewritten (signals_append_only)
//   · a stored total always covers at least MIN_PEOPLE people (a CHECK on signal_days)
const { SQL_NOW, wireNow } = require('@jkos/weave/server');
const { KINDS, MAX_BATCH } = require('./vocabulary');

/** Details are kept this long. The daily totals that outlive them name nobody. */
const RETENTION_MONTHS = 13;
/** A total over fewer people than this is not shown and not kept. */
const MIN_PEOPLE = 3;
/** Per person per day: far above real use, low enough that a looping client cannot fill the disk. */
const MAX_PER_DAY = 5000;
const MAX_TEXT = 200;

const DDL = `
  CREATE TABLE IF NOT EXISTS signals (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id  INTEGER NOT NULL,
    at       TEXT    NOT NULL DEFAULT (${SQL_NOW}),
    kind     TEXT    NOT NULL CHECK (kind IN (${KINDS.map((k) => `'${k}'`).join(', ')})),
    surface  TEXT    NOT NULL DEFAULT 'other',
    item_ref INTEGER,
    value    INTEGER,
    text     TEXT    CHECK (text IS NULL OR length(text) <= ${MAX_TEXT})
  );
  CREATE INDEX IF NOT EXISTS idx_signals_user_at ON signals(user_id, at);
  CREATE INDEX IF NOT EXISTS idx_signals_at ON signals(at);

  CREATE TABLE IF NOT EXISTS signal_settings (
    user_id    INTEGER PRIMARY KEY,
    recording  INTEGER NOT NULL DEFAULT 1 CHECK (recording IN (0, 1)),
    noticed_at TEXT
  );

  CREATE TABLE IF NOT EXISTS signal_days (
    day     TEXT    NOT NULL,
    kind    TEXT    NOT NULL,
    surface TEXT    NOT NULL,
    events  INTEGER NOT NULL,
    people  INTEGER NOT NULL CHECK (people >= ${MIN_PEOPLE}),
    PRIMARY KEY (day, kind, surface)
  );

  DROP TRIGGER IF EXISTS signals_respect_switch;
  CREATE TRIGGER signals_respect_switch BEFORE INSERT ON signals
    FOR EACH ROW WHEN EXISTS (SELECT 1 FROM signal_settings WHERE user_id = NEW.user_id AND recording = 0)
    BEGIN SELECT RAISE(IGNORE); END;
  DROP TRIGGER IF EXISTS signals_append_only;
  CREATE TRIGGER signals_append_only BEFORE UPDATE ON signals
    BEGIN SELECT RAISE(ABORT, 'signals are append-only'); END;
`;

/** The first day still kept in detail, as YYYY-MM-DD (UTC). Whole days only, so a day is
 *  totalled once, complete. */
function keptFrom(now = new Date()) {
  const d = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - RETENTION_MONTHS, 1));
  const lastDay = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate();
  d.setUTCDate(Math.min(now.getUTCDate(), lastDay));
  return d.toISOString().slice(0, 10);
}

/** Where something happened, reduced to a place: no query string, no ids, no names. */
function cleanSurface(raw) {
  const s = String(raw ?? '').split(/[?#]/)[0].replace(/\d+/g, ':id').toLowerCase();
  return /^[a-z0-9_./:-]{1,80}$/.test(s) ? s : 'other';
}

/** One event as the client sent it → a row, or a sentence saying what is wrong with it. PURE. */
function readEvent(e) {
  if (!e || typeof e !== 'object') return { error: 'each event must be an object' };
  if (!KINDS.includes(e.kind)) return { error: `kind must be one of: ${KINDS.join(', ')}` };
  for (const f of ['item_ref', 'value']) {
    if (e[f] != null && !(Number.isSafeInteger(e[f]) && e[f] >= 0)) return { error: `${f} must be a whole number` };
  }
  if (e.text != null && typeof e.text !== 'string') return { error: 'text must be a string' };
  return { row: {
    kind: e.kind, surface: cleanSurface(e.surface), item_ref: e.item_ref ?? null, value: e.value ?? null,
    text: e.text ? [...e.text.trim()].slice(0, MAX_TEXT).join('') || null : null,
  } };
}

function createSignalStore(db) {
  const insert = db.prepare('INSERT INTO signals (user_id, kind, surface, item_ref, value, text) VALUES (@user, @kind, @surface, @item_ref, @value, @text)');
  const today = db.prepare("SELECT COUNT(*) AS n FROM signals WHERE user_id = ? AND at >= strftime('%Y-%m-%dT00:00:00.000Z', 'now')");

  /* No scheduler in this suite (a standing decision): the sweep rides the traffic, at most
     once a day. Totals and deletion are one transaction, so a day is never counted twice or
     lost between the two. */
  let swept = null;
  const sweep = db.transaction((from) => {
    db.prepare(`INSERT OR IGNORE INTO signal_days (day, kind, surface, events, people)
                SELECT substr(at, 1, 10), kind, surface, COUNT(*), COUNT(DISTINCT user_id) FROM signals
                 WHERE at < ? GROUP BY 1, 2, 3 HAVING COUNT(DISTINCT user_id) >= ${MIN_PEOPLE}`).run(from);
    return db.prepare('DELETE FROM signals WHERE at < ?').run(from).changes;
  });
  function sweepIfDue() {
    const from = keptFrom();
    if (swept === from) return;
    sweep(from);
    swept = from;
  }

  function settings(user) {
    const r = db.prepare('SELECT recording, noticed_at FROM signal_settings WHERE user_id = ?').get(user);
    return { recording: r ? r.recording === 1 : true, noticed_at: r?.noticed_at ?? null, kept_months: RETENTION_MONTHS };
  }

  return {
    sweepIfDue,
    settings,
    /** Turning it either way is also having seen the notice. */
    setSettings(user, { recording }) {
      db.prepare(`INSERT INTO signal_settings (user_id, recording, noticed_at) VALUES (?, ?, ?)
                  ON CONFLICT(user_id) DO UPDATE SET recording = excluded.recording, noticed_at = COALESCE(noticed_at, excluded.noticed_at)`)
        .run(user, recording ? 1 : 0, wireNow());
      return settings(user);
    },
    record: db.transaction((user, rows) => {
      let room = MAX_PER_DAY - today.get(user).n;
      let recorded = 0;
      for (const row of rows) {
        if (room-- <= 0) break;
        recorded += insert.run({ user, ...row }).changes;
      }
      return recorded;
    }),
    list(user, { where = '', params = [], limit }) {
      return db.prepare(`SELECT id, at, kind, surface, item_ref, value, text FROM signals
                          WHERE user_id = ?${where} ORDER BY id DESC LIMIT ?`).all(user, ...params, limit);
    },
    everything(user) {
      const all = (sql) => db.prepare(sql).all(user);
      return {
        exported_at: wireNow(),
        settings: settings(user),
        signals: all('SELECT id, at, kind, surface, item_ref, value, text FROM signals WHERE user_id = ? ORDER BY id'),
        history: all(`SELECT h.started_at, h.ms_played, h.completed, h.context, t.title, t.artist, t.album
                        FROM history h LEFT JOIN tracks t ON t.id = CAST(h.item_ref AS INTEGER) WHERE h.user_id = ? ORDER BY h.id`),
        book_history: all(`SELECT h.started_at, h.ms_played, h.completed, b.title, b.author
                             FROM book_history h LEFT JOIN books b ON b.id = CAST(h.item_ref AS INTEGER) WHERE h.user_id = ? ORDER BY h.id`),
      };
    },
    /** Every detail, and the mixes built from them. Play history is a separate record and stays. */
    erase: db.transaction((user) => {
      db.prepare('DELETE FROM daily_mixes WHERE user_id = ?').run(user);
      return db.prepare('DELETE FROM signals WHERE user_id = ?').run(user).changes;
    }),
    /** One month by day, kind and place. A group under MIN_PEOPLE says only that it exists. */
    totals(month) {
      const live = db.prepare(`SELECT substr(at, 1, 10) AS day, kind, surface, COUNT(*) AS events, COUNT(DISTINCT user_id) AS people
                                 FROM signals WHERE substr(at, 1, 7) = ? GROUP BY 1, 2, 3`).all(month);
      const kept = db.prepare('SELECT day, kind, surface, events, people FROM signal_days WHERE substr(day, 1, 7) = ?').all(month);
      return [...kept, ...live]
        .map((r) => (r.people >= MIN_PEOPLE ? { ...r, hidden: false } : { ...r, events: null, people: null, hidden: true }))
        .sort((a, b) => b.day.localeCompare(a.day) || a.kind.localeCompare(b.kind) || a.surface.localeCompare(b.surface));
    },
  };
}

module.exports = { DDL, KINDS, MAX_BATCH, MAX_TEXT, MIN_PEOPLE, MAX_PER_DAY, RETENTION_MONTHS, createSignalStore, readEvent, cleanSurface, keptFrom };
