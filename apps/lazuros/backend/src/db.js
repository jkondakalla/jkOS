'use strict';
// db.js — the job queue's one table, and the rules the database itself keeps.
const Database = require('better-sqlite3');
const { SQL_NOW, IDEMPOTENCY_DDL } = require('@jkos/weave/server');
const { JOB_STATUSES } = require('../docs');

const MIGRATIONS = [
  {
    id: 1, name: 'create_jobs',
    sql: `
      CREATE TABLE jobs (
        id         TEXT PRIMARY KEY,
        user_id    TEXT NOT NULL,
        capability TEXT NOT NULL,
        status     TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN (${JOB_STATUSES.map((s) => `'${s}'`).join(', ')})),
        payload    TEXT,              -- what was asked; dropped the moment the job ends (jobs_forget)
        result     TEXT,
        model      TEXT,
        error      TEXT,
        attempts   INTEGER NOT NULL DEFAULT 0,
        created_at TEXT NOT NULL DEFAULT (${SQL_NOW}),
        updated_at TEXT NOT NULL DEFAULT (${SQL_NOW})
      );
      CREATE INDEX idx_jobs_user ON jobs(user_id, created_at);
      CREATE INDEX idx_jobs_open ON jobs(status, created_at);

      -- A job belongs to whoever asked, for good.
      CREATE TRIGGER jobs_owner_fixed BEFORE UPDATE OF user_id ON jobs WHEN NEW.user_id IS NOT OLD.user_id
        BEGIN SELECT RAISE(ABORT, 'a job cannot change owner'); END;
      -- DONE and FAILED are ends: a finished answer is never rewritten.
      CREATE TRIGGER jobs_end_final BEFORE UPDATE ON jobs WHEN OLD.status IN ('DONE', 'FAILED')
        AND (NEW.status IS NOT OLD.status OR NEW.result IS NOT OLD.result OR NEW.error IS NOT OLD.error)
        BEGIN SELECT RAISE(ABORT, 'a finished job cannot change'); END;
      -- What was asked is kept only while it is needed.
      CREATE TRIGGER jobs_forget AFTER UPDATE OF status ON jobs WHEN NEW.status IN ('DONE', 'FAILED') AND NEW.payload IS NOT NULL
        BEGIN UPDATE jobs SET payload = NULL WHERE id = NEW.id; END;
    `,
  },
  { id: 2, name: 'idempotency', sql: IDEMPOTENCY_DDL },
];

function openDb(file) {
  const db = new Database(file);
  db.pragma('journal_mode = WAL');
  db.pragma('secure_delete = ON');   // a forgotten question is overwritten, not just unlinked
  db.exec(`CREATE TABLE IF NOT EXISTS migrations (id INTEGER PRIMARY KEY, name TEXT, run_at TEXT DEFAULT (${SQL_NOW}))`);
  const applied = new Set(db.prepare('SELECT id FROM migrations').all().map((r) => r.id));
  for (const m of MIGRATIONS) {
    if (applied.has(m.id)) continue;
    db.transaction(() => {
      db.exec(m.sql);
      db.prepare('INSERT INTO migrations (id, name) VALUES (?, ?)').run(m.id, m.name);
    })();
    console.log(`[migration] applied: ${m.name}`);
  }
  return db;
}

module.exports = { openDb };
