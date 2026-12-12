'use strict';
// schema.js — SylibOS's tables, as forward-only migrations.
//
// Two halves in one file:
//   LIBRARY  what can be learned. Shared by everyone, written only by a pack import.
//            subject → course → node (a unit/lesson) → item → facet → exercise
//   LEARNER  what one person knows. Every row carries user_id.
//
// An ITEM is any thing worth knowing (a character, a word, a term, a rule, a formula).
// Its `kind` and `payload` are the pack's business; the core never reads the payload.
// A FACET is one thing to remember about an item (its meaning, its writing, its
// definition, when it applies) and is what gets scheduled. An EXERCISE is one way of
// asking about a facet; `kind` names a plug-in in ./kinds.
//
// Library rows are never deleted on re-import, only marked retired, because a
// learner's reviews point at them. Times on learner rows are epoch milliseconds (the
// engine's unit), so no conversion sits between the database and the scheduler.

const MIGRATIONS = [
  {
    id: 1, name: 'library',
    up(d) {
      d.exec(`
        CREATE TABLE subjects (
          id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT,
          meta TEXT NOT NULL DEFAULT '{}', updated_at INTEGER NOT NULL
        );
        CREATE TABLE courses (
          id TEXT PRIMARY KEY, subject_id TEXT NOT NULL REFERENCES subjects(id),
          title TEXT NOT NULL, description TEXT, version INTEGER NOT NULL,
          digest TEXT NOT NULL, meta TEXT NOT NULL DEFAULT '{}', updated_at INTEGER NOT NULL
        );
        CREATE TABLE nodes (
          id TEXT PRIMARY KEY, course_id TEXT NOT NULL REFERENCES courses(id),
          title TEXT NOT NULL, description TEXT, position INTEGER NOT NULL,
          retired INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX nodes_course ON nodes(course_id, position);
        CREATE TABLE items (
          id TEXT PRIMARY KEY, course_id TEXT NOT NULL REFERENCES courses(id),
          node_id TEXT NOT NULL REFERENCES nodes(id), kind TEXT NOT NULL,
          title TEXT NOT NULL, payload TEXT NOT NULL DEFAULT '{}', position INTEGER NOT NULL,
          retired INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX items_course ON items(course_id, position);
        CREATE TABLE item_requires (
          item_id TEXT NOT NULL REFERENCES items(id),
          requires_id TEXT NOT NULL REFERENCES items(id),
          PRIMARY KEY (item_id, requires_id)
        );
        CREATE TABLE facets (
          id TEXT PRIMARY KEY, item_id TEXT NOT NULL REFERENCES items(id),
          name TEXT NOT NULL, position INTEGER NOT NULL,
          requires TEXT NOT NULL DEFAULT '[]', retired INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX facets_item ON facets(item_id);
        CREATE TABLE exercises (
          id TEXT PRIMARY KEY, facet_id TEXT NOT NULL REFERENCES facets(id),
          kind TEXT NOT NULL, prompt TEXT NOT NULL DEFAULT '{}', answer TEXT NOT NULL,
          position INTEGER NOT NULL, retired INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX exercises_facet ON exercises(facet_id);
        CREATE TABLE media (
          sha256 TEXT PRIMARY KEY, mime TEXT NOT NULL, bytes INTEGER NOT NULL,
          created_at INTEGER NOT NULL
        );
        CREATE TABLE sources (
          course_id TEXT NOT NULL REFERENCES courses(id), id TEXT NOT NULL,
          title TEXT NOT NULL, url TEXT, license TEXT NOT NULL, attribution TEXT,
          PRIMARY KEY (course_id, id)
        );
      `);
    },
  },
  {
    id: 2, name: 'learner',
    up(d) {
      d.exec(`
        CREATE TABLE enrollments (
          user_id TEXT NOT NULL, course_id TEXT NOT NULL REFERENCES courses(id),
          enrolled_at INTEGER NOT NULL, PRIMARY KEY (user_id, course_id)
        );
        CREATE TABLE facet_state (
          user_id TEXT NOT NULL, facet_id TEXT NOT NULL REFERENCES facets(id),
          state TEXT NOT NULL, variants_ok TEXT NOT NULL DEFAULT '[]',
          streak INTEGER NOT NULL DEFAULT 0, stability REAL, difficulty REAL,
          reps INTEGER NOT NULL DEFAULT 0, lapses INTEGER NOT NULL DEFAULT 0,
          last_review_at INTEGER, due_at INTEGER, updated_at INTEGER NOT NULL,
          PRIMARY KEY (user_id, facet_id)
        );
        CREATE INDEX facet_state_due ON facet_state(user_id, due_at);
        CREATE INDEX facet_state_updated ON facet_state(user_id, updated_at);
        -- The append-only record. The device mints the id (a UUID), so a review sent
        -- twice by a watch that lost its connection mid-upload lands once.
        CREATE TABLE reviews (
          user_id TEXT NOT NULL, id TEXT NOT NULL,
          facet_id TEXT NOT NULL REFERENCES facets(id), exercise_id TEXT,
          device_id TEXT, grade INTEGER NOT NULL, correct INTEGER NOT NULL, score REAL,
          ms INTEGER, answered_at INTEGER NOT NULL, received_at INTEGER NOT NULL,
          PRIMARY KEY (user_id, id)
        );
        CREATE INDEX reviews_facet ON reviews(user_id, facet_id, answered_at);
        CREATE INDEX reviews_time ON reviews(user_id, answered_at);
        CREATE TABLE settings (
          user_id TEXT PRIMARY KEY, data TEXT NOT NULL, updated_at INTEGER NOT NULL
        );
        CREATE TABLE devices (
          user_id TEXT NOT NULL, id TEXT NOT NULL, name TEXT, kinds TEXT NOT NULL DEFAULT '[]',
          last_seen INTEGER NOT NULL, PRIMARY KEY (user_id, id)
        );
      `);
    },
  },
];

function runMigrations(db, log = console.log) {
  db.exec(`CREATE TABLE IF NOT EXISTS migrations (
    id INTEGER PRIMARY KEY, name TEXT, run_at TEXT DEFAULT (datetime('now'))
  )`);
  const applied = new Set(db.prepare('SELECT id FROM migrations').all().map((r) => r.id));
  for (const m of MIGRATIONS) {
    if (applied.has(m.id)) continue;
    db.transaction(() => {
      m.up(db);
      db.prepare('INSERT INTO migrations (id, name) VALUES (?, ?)').run(m.id, m.name);
    })();
    log(`[migration] applied: ${m.name}`);
  }
}

module.exports = { MIGRATIONS, runMigrations };
