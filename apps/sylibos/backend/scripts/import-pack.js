#!/usr/bin/env node
'use strict';
// import-pack.js — load a course pack (JSON + its media files) into SylibOS.
//
//   node scripts/import-pack.js <pack.json> [--db /data/sylibos.db] [--media /data/media] [--check]
//
// On the server:  docker exec sylibos-app node scripts/import-pack.js /data/import/<pack>/pack.json
// --check validates without writing anything. Media files are read from paths relative
// to the pack file and stored by sha256. Safe to re-run: a re-import is an upsert, and
// rows the new pack drops are retired, never deleted.
const fs = require('fs');
const path = require('path');
const Database = require('better-sqlite3');
const { runMigrations } = require('../src/schema');
const { importPack, validatePack } = require('../src/packs');

const args = process.argv.slice(2);
const flag = (name) => { const i = args.indexOf(name); return i >= 0 ? args.splice(i, 2)[1] : null; };
const check = args.includes('--check') && args.splice(args.indexOf('--check'), 1);
const dbPath = flag('--db') || process.env.DB_PATH || path.join(__dirname, '..', 'sylibos.db');
const mediaDir = flag('--media') || process.env.MEDIA_DIR || path.join(path.dirname(dbPath), 'media');
const file = args[0];
if (!file) { console.error('usage: import-pack.js <pack.json> [--db path] [--media dir] [--check]'); process.exit(2); }

let pack;
try { pack = JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) { console.error(`✗ cannot read ${file}: ${e.message}`); process.exit(1); }

if (check) {
  const errs = validatePack(pack, { knownMedia: () => true });
  if (errs.length) { errs.forEach((e) => console.error(`✗ ${e}`)); process.exit(1); }
  console.log(`✓ ${pack.course.id} v${pack.course.version} is valid (${pack.items.length} items)`);
  process.exit(0);
}

const db = new Database(dbPath);
db.pragma('journal_mode = WAL');
db.pragma('foreign_keys = ON');
runMigrations(db);
const out = importPack(db, pack, { packDir: path.dirname(path.resolve(file)), mediaDir });
if (!out.ok) { out.errors.forEach((e) => console.error(`✗ ${e}`)); process.exit(1); }
console.log(`✓ imported ${out.course} v${out.version}: ${JSON.stringify(out.counts)}`);
