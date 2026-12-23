// db.js — two tables: the one setting, and the record of what people and the watcher did to the printer.
// The record can be added to and nothing else; the database itself refuses an edit or a delete.
import Database from 'better-sqlite3'

export function openDb(path) {
  const db = new Database(path)
  db.pragma('journal_mode = WAL')
  db.exec(`
    CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS events (
      id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, who TEXT NOT NULL, kind TEXT NOT NULL,
      text TEXT NOT NULL, print TEXT, score REAL, picture BLOB);
    CREATE TRIGGER IF NOT EXISTS events_no_update BEFORE UPDATE ON events BEGIN SELECT RAISE(ABORT, 'the record cannot be changed'); END;
    CREATE TRIGGER IF NOT EXISTS events_no_delete BEFORE DELETE ON events BEGIN SELECT RAISE(ABORT, 'the record cannot be changed'); END;`)
  const add = db.prepare('INSERT INTO events (at, who, kind, text, print, score, picture) VALUES (?, ?, ?, ?, ?, ?, ?)')
  return {
    raw: db,
    get: (key, fallback) => db.prepare('SELECT value FROM settings WHERE key = ?').get(key)?.value ?? fallback,
    set: (key, value) => db.prepare('INSERT INTO settings VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value').run(key, value),
    log: ({ who, kind, text, print = null, score = null, picture = null }) => add.run(Date.now(), who, kind, text, print, score, picture),
    events: (limit) => db.prepare('SELECT id, at, who, kind, text, print, score, picture IS NOT NULL AS picture FROM events ORDER BY id DESC LIMIT ?').all(limit),
    picture: (id) => db.prepare('SELECT picture FROM events WHERE id = ?').get(id)?.picture ?? null,
  }
}
