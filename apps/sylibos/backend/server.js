'use strict';
// SylibOS backend — a general learning engine.
//
// Rebuilt from nothing in December 2026 (the earlier SylibOS was retired in jkAuth
// migration 021 and nothing was carried over). What it does:
//   · holds COURSES of any subject, imported as packs (src/packs.js)
//   · schedules what each person should practise next: two-variant mastery, then
//     FSRS-5 (src/engine), the same engine the watch runs offline
//   · checks answers it can check (src/kinds) and records every answer, idempotently,
//     from any device (src/learner.js)
// Mandarin, AML compliance and calculus are three packs on the same routes; nothing
// here names a subject. Every /api route is declared in ./discovery.js.
const express      = require('express');
const fs           = require('fs');
const path         = require('path');
const Database     = require('better-sqlite3');
const cookieParser = require('cookie-parser');
const {
  weaveCors, weaveAuth, weaveWriteGate, healthHandler, serveCapabilities, serveDatasets, idempotencyKeyError,
} = require('@jkos/weave/server');
const { resolveIssuer } = require('@jkos/auth-middleware');
const { CAPABILITIES, DATASETS } = require('./discovery');
const { runMigrations } = require('./src/schema');
const packs = require('./src/packs');
const L = require('./src/learner');
const { KINDS } = require('./src/kinds');

/* ── Env ───────────────────────────────────────────────────────────────── */
const PORT       = process.env.PORT       || 3012;
const DB_PATH    = process.env.DB_PATH    || path.join(__dirname, 'sylibos.db');
const MEDIA_DIR  = process.env.MEDIA_DIR  || path.join(path.dirname(DB_PATH), 'media');
const STATIC_DIR = process.env.STATIC_DIR || path.join(__dirname, '..', 'dist');
const SHELL_URL  = (process.env.SHELL_URL || 'http://localhost:3000').replace(/\/$/, '');

const ALLOWED_ORIGINS = new Set(
  [SHELL_URL, ...(process.env.ALLOWED_ORIGINS || '').split(',')]
    .map(s => s.trim().replace(/\/$/, '')).filter(Boolean)
);

const JKOS_AUTH_PUBLIC_KEY = (process.env.JKOS_AUTH_PUBLIC_KEY || '').trim();
const JKOS_AUTH_ISSUER     = resolveIssuer();
const JKOS_AUTH_JWKS_URI   = (process.env.JKOS_AUTH_JWKS_URI  || '').trim();

/* ── Database ──────────────────────────────────────────────────────────── */
const db = new Database(DB_PATH);
db.pragma('journal_mode = WAL');
db.pragma('foreign_keys = ON');

/* ── Express app ───────────────────────────────────────────────────────── */
const app = express();
app.set('trust proxy', 1);
app.use(cookieParser());
/* A pack is the one big body (a course of thousands of items); everything else is small. */
const smallJson = express.json({ limit: '1mb' });
const packJson = express.json({ limit: '25mb' });
app.use((req, res, next) => (req.path === '/api/packs' ? packJson : smallJson)(req, res, next));
app.use(weaveCors(() => [...ALLOWED_ORIGINS]));

const PUBLIC_PATHS = ['/api/capabilities', '/api/datasets'];
const authMiddleware = weaveAuth({ publicKey: JKOS_AUTH_PUBLIC_KEY, jwksUri: JKOS_AUTH_JWKS_URI, issuer: JKOS_AUTH_ISSUER });
app.use((req, res, next) => {
  if (!req.path.startsWith('/api')) return next();
  if (PUBLIC_PATHS.some(p => req.path === p)) return next();
  authMiddleware(req, res, next);
});
/* POST/PATCH/DELETE need sylibos:write. (The gate does not cover PUT, so no route here
   uses PUT: settings change by PATCH.) */
app.use(weaveWriteGate({ scope: 'sylibos:write' }));

app.get('/health', healthHandler('sylibos'));
app.get('/api/capabilities', serveCapabilities(CAPABILITIES));
app.get('/api/datasets', serveDatasets(DATASETS));
app.get('/api/auth/me', (req, res) => res.json({ user: req.user }));

/* ── helpers ───────────────────────────────────────────────────────────── */
const uid = (req) => String(req.user.sub);
const bad = (res, errors, status = 400) => res.status(status).json({ error: errors[0], errors });
const intQ = (v, lo, hi, dflt) => {
  if (v == null || v === '') return dflt;
  const n = Number(v);
  return Number.isInteger(n) && n >= lo && n <= hi ? n : NaN;
};
const P = (s, d) => { try { return JSON.parse(s); } catch { return d; } };

function courseRow(c, userId) {
  const enrolled = !!db.prepare('SELECT 1 FROM enrollments WHERE user_id = ? AND course_id = ?').get(userId, c.id);
  const progress = L.courseProgress(db, userId, c.id);
  return {
    id: c.id, subject: c.subject_id, subject_title: c.subject_title, title: c.title, description: c.description,
    version: c.version, digest: c.digest, facets: progress.total, enrolled,
    progress: enrolled ? { ...progress.levels, due: progress.due } : null,
  };
}
const COURSE_SQL = 'SELECT c.*, s.title AS subject_title FROM courses c JOIN subjects s ON s.id = c.subject_id';
const courseOr404 = (req, res) => {
  const c = db.prepare(`${COURSE_SQL} WHERE c.id = ?`).get(req.params.id);
  if (!c) res.status(404).json({ error: 'No such course' });
  return c;
};

/* ── Courses ───────────────────────────────────────────────────────────── */
app.get('/api/courses', (req, res) => {
  res.json(db.prepare(`${COURSE_SQL} ORDER BY s.title, c.title`).all().map((c) => courseRow(c, uid(req))));
});

app.get('/api/courses/:id', (req, res) => {
  const c = courseOr404(req, res); if (!c) return;
  const nodes = db.prepare('SELECT id, title, description FROM nodes WHERE course_id = ? AND retired = 0 ORDER BY position').all(c.id)
    .map((n) => (n.description == null ? { id: n.id, title: n.title } : n));
  res.json({ ...courseRow(c, uid(req)), nodes });
});

app.get('/api/courses/:id/pack', (req, res) => {
  const c = courseOr404(req, res); if (!c) return;
  const etag = `"${c.digest}"`;
  res.set('ETag', etag);
  res.set('Cache-Control', 'private, no-cache');
  if (req.get('If-None-Match') === etag) return res.status(304).end();
  res.json(packs.exportCourse(db, c.id));
});

app.get('/api/courses/:id/state', (req, res) => {
  const c = courseOr404(req, res); if (!c) return;
  const since = intQ(req.query.since, 0, Number.MAX_SAFE_INTEGER, 0);
  if (Number.isNaN(since)) return bad(res, ['since must be epoch milliseconds']);
  res.json(L.courseState(db, uid(req), c.id, since));
});

app.get('/api/courses/:id/lesson', (req, res) => {
  const c = courseOr404(req, res); if (!c) return;
  const kinds = req.query.kinds ? String(req.query.kinds).split(',').map((s) => s.trim()).filter(Boolean) : undefined;
  const unknown = (kinds || []).filter((k) => !KINDS[k]);
  if (unknown.length) return bad(res, [`unknown exercise kinds: ${unknown.join(', ')}`]);
  const size = intQ(req.query.size, 1, 50, undefined);
  const newLimit = intQ(req.query.new, 0, 200, undefined);
  if (Number.isNaN(size)) return bad(res, ['size must be 1 to 50']);
  if (Number.isNaN(newLimit)) return bad(res, ['new must be 0 to 200']);
  res.json(L.nextLesson(db, uid(req), c.id, { kinds, size, newLimit }));
});

/* ── Enrolments ────────────────────────────────────────────────────────── */
app.post('/api/enrollments', (req, res) => {
  const course = req.body?.course;
  if (typeof course !== 'string' || !course || course.length > 160) return bad(res, ['course is required']);
  const row = L.enroll(db, uid(req), course);
  if (!row) return res.status(404).json({ error: 'No such course' });
  res.status(201).json(row);
});

app.delete('/api/enrollments/:course', (req, res) => {
  res.json({ removed: L.unenroll(db, uid(req), req.params.course) });
});

/* ── Answers ───────────────────────────────────────────────────────────── */
app.post('/api/reviews', (req, res) => {
  const keyErr = idempotencyKeyError(req.body);
  if (keyErr) return bad(res, [keyErr]);
  const out = L.recordReviews(db, uid(req), req.body?.reviews);
  if (!out.ok) return bad(res, out.errors);
  res.status(201).json({ results: out.results, states: out.states });
});

app.get('/api/reviews', (req, res) => {
  const since = intQ(req.query.since, 0, Number.MAX_SAFE_INTEGER, 0);
  const limit = intQ(req.query.limit, 1, 1000, 100);
  if (Number.isNaN(since) || Number.isNaN(limit)) return bad(res, ['since must be epoch ms and limit 1 to 1000']);
  const rows = db.prepare(`SELECT id, facet_id, exercise_id, device_id, grade, correct, score, ms, answered_at FROM reviews
    WHERE user_id = ? AND answered_at > ? ORDER BY answered_at DESC, id LIMIT ?`).all(uid(req), since, limit);
  res.json(rows.map((r) => ({
    id: r.id, facet: r.facet_id, exercise: r.exercise_id, device: r.device_id, grade: r.grade,
    correct: !!r.correct, score: r.score, ms: r.ms, at: r.answered_at,
  })));
});

/* ── Settings and devices ──────────────────────────────────────────────── */
app.get('/api/settings', (req, res) => res.json(L.getSettings(db, uid(req))));
app.patch('/api/settings', (req, res) => {
  const out = L.patchSettings(db, uid(req), req.body);
  if (!out.ok) return bad(res, out.errors);
  res.json(out.settings);
});

app.get('/api/devices', (req, res) => {
  res.json(db.prepare('SELECT id, name, kinds, last_seen FROM devices WHERE user_id = ? ORDER BY last_seen DESC').all(uid(req))
    .map((d) => ({ id: d.id, name: d.name, kinds: P(d.kinds, []), lastSeen: d.last_seen })));
});
app.post('/api/devices', (req, res) => {
  const out = L.registerDevice(db, uid(req), req.body || {});
  if (!out.ok) return bad(res, out.errors);
  res.status(201).json(out.device);
});

/* ── Exercise kinds and media ──────────────────────────────────────────── */
app.get('/api/kinds', (_req, res) => {
  res.json(Object.values(KINDS).map((k) => ({ id: k.id, label: k.label, gradedBy: k.gradedBy })));
});

app.get('/api/media/:sha256', (req, res) => {
  const sha = req.params.sha256;
  if (!/^[0-9a-f]{64}$/.test(sha)) return res.status(404).json({ error: 'Not found' });
  const row = db.prepare('SELECT mime FROM media WHERE sha256 = ?').get(sha);
  const file = packs.mediaPath(MEDIA_DIR, sha);
  if (!row || !fs.existsSync(file)) return res.status(404).json({ error: 'Not found' });
  res.set('Content-Type', row.mime);
  res.set('Cache-Control', 'private, max-age=31536000, immutable');
  res.sendFile(file);
});

/* ── Packs (admin) ─────────────────────────────────────────────────────── */
app.post('/api/packs', (req, res) => {
  if (req.user?.role !== 'admin') return res.status(403).json({ error: 'Only an admin can import courses' });
  const out = packs.importPack(db, req.body?.pack, { mediaDir: MEDIA_DIR });
  if (!out.ok) return bad(res, out.errors, 422);
  res.status(201).json({ course: out.course, version: out.version, counts: out.counts });
});

/* ── Static + SPA fallback ─────────────────────────────────────────────── */
app.all('/api/*', (_req, res) => res.status(404).json({ error: 'Not found' }));
app.use(express.static(STATIC_DIR));
app.get('*', (req, res) => {
  res.sendFile(path.join(STATIC_DIR, 'index.html'), err => {
    if (err) res.status(404).json({ error: 'Not found' });
  });
});

/* ── Boot ──────────────────────────────────────────────────────────────── */
function boot() {
  runMigrations(db);
  app.listen(PORT, () => console.log(`SylibOS running on :${PORT}`));
}

boot();
