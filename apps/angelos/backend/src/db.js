'use strict';
// db.js — headlines (a cache, kept a week), the reports made from them, and what each person follows.
// Nothing here records who read what.
const Database = require('better-sqlite3');
const { SQL_NOW } = require('@jkos/weave/server');

function openDb(path) {
  const db = new Database(path);
  db.pragma('journal_mode = WAL');
  db.exec(`
    CREATE TABLE IF NOT EXISTS articles (
      id TEXT PRIMARY KEY, source TEXT NOT NULL, section TEXT, title TEXT NOT NULL, summary TEXT NOT NULL DEFAULT '',
      url TEXT NOT NULL CHECK (url LIKE 'https://%'), at INTEGER NOT NULL, story TEXT);
    CREATE INDEX IF NOT EXISTS idx_articles_at ON articles(at);
    CREATE TABLE IF NOT EXISTS feeds (url TEXT PRIMARY KEY, etag TEXT, modified TEXT, ok_at INTEGER, problem TEXT);
    CREATE TABLE IF NOT EXISTS reports (
      story TEXT PRIMARY KEY, body TEXT NOT NULL, outlets INTEGER NOT NULL, written_at TEXT NOT NULL DEFAULT (${SQL_NOW}));
    CREATE TABLE IF NOT EXISTS settings (user_id TEXT PRIMARY KEY, topics TEXT NOT NULL DEFAULT '[]', ai INTEGER NOT NULL DEFAULT 1 CHECK (ai IN (0, 1)));`);
  // Pictures came later. The feeds are then read again in full, or the articles already here would go without.
  if (!db.prepare("SELECT 1 FROM pragma_table_info('articles') WHERE name = 'picture'").get()) {
    db.exec("ALTER TABLE articles ADD COLUMN picture TEXT CHECK (picture IS NULL OR picture LIKE 'https://%'); UPDATE feeds SET etag = NULL, modified = NULL;");
  }
  return db;
}
module.exports = { openDb };
