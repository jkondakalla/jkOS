'use strict';
// learner.js — one person's side: enrolments, answers, what they know, settings.
//
// The review log is the truth; facet_state is a cache the engine can rebuild from it
// (mastery.replay). Answers arrive late and out of order (a watch offline for a day,
// then the phone, then the web), so an answer older than a facet's last one triggers a
// replay of that facet instead of being applied on top.

const { mastery: M, session: S } = require('./engine');
const { getKind, gradeResponse } = require('./kinds');

const J = JSON.stringify;
const P = (s, d) => { try { return JSON.parse(s); } catch { return d; } };

/* ── settings ─────────────────────────────────────────────────────────────── */

const DEFAULT_SETTINGS = Object.freeze({
  newPerDay: 10,
  lessonSize: 10,
  timeZone: 'UTC',
  // Nudges are scheduled ON THE WATCH (the suite runs no cron); these are its inputs.
  nudges: { enabled: true, perDay: 4, minGapMinutes: 90, windows: [{ start: '09:00', end: '21:00' }] },
});

const HHMM = /^([01]\d|2[0-3]):[0-5]\d$/;

/** Validate a partial settings patch. Returns [clean, errors]. */
function checkSettings(patch) {
  const errs = [];
  const out = {};
  if (!patch || typeof patch !== 'object' || Array.isArray(patch)) return [{}, ['settings must be an object']];
  for (const [k, v] of Object.entries(patch)) {
    if (k === 'newPerDay' || k === 'lessonSize') {
      const max = k === 'newPerDay' ? 200 : 50;
      if (!Number.isInteger(v) || v < 0 || v > max || (k === 'lessonSize' && v < 1)) errs.push(`${k} must be a whole number up to ${max}`);
      else out[k] = v;
    } else if (k === 'timeZone') {
      try { new Intl.DateTimeFormat('en-US', { timeZone: v }); out.timeZone = v; } catch { errs.push('timeZone must be an IANA zone like America/Chicago'); }
    } else if (k === 'nudges') {
      if (!v || typeof v !== 'object') { errs.push('nudges must be an object'); continue; }
      const n = {};
      if ('enabled' in v) { if (typeof v.enabled !== 'boolean') errs.push('nudges.enabled must be true or false'); else n.enabled = v.enabled; }
      if ('perDay' in v) { if (!Number.isInteger(v.perDay) || v.perDay < 0 || v.perDay > 12) errs.push('nudges.perDay must be 0 to 12'); else n.perDay = v.perDay; }
      if ('minGapMinutes' in v) { if (!Number.isInteger(v.minGapMinutes) || v.minGapMinutes < 15 || v.minGapMinutes > 720) errs.push('nudges.minGapMinutes must be 15 to 720'); else n.minGapMinutes = v.minGapMinutes; }
      if ('windows' in v) {
        const ok = Array.isArray(v.windows) && v.windows.length <= 4 && v.windows.every((w) => w && HHMM.test(w.start) && HHMM.test(w.end) && w.start < w.end);
        if (!ok) errs.push('nudges.windows must be up to 4 {start, end} pairs as HH:MM, start before end');
        else n.windows = v.windows.map((w) => ({ start: w.start, end: w.end }));
      }
      out.nudges = n;
    } else {
      errs.push(`unknown setting '${k}'`);
    }
  }
  return [out, errs];
}

function getSettings(db, userId) {
  const row = db.prepare('SELECT data FROM settings WHERE user_id = ?').get(userId);
  const saved = row ? P(row.data, {}) : {};
  return { ...DEFAULT_SETTINGS, ...saved, nudges: { ...DEFAULT_SETTINGS.nudges, ...(saved.nudges || {}) } };
}

function patchSettings(db, userId, patch, now = Date.now()) {
  const [clean, errors] = checkSettings(patch);
  if (errors.length) return { ok: false, errors };
  const cur = getSettings(db, userId);
  const next = { ...cur, ...clean, nudges: { ...cur.nudges, ...(clean.nudges || {}) } };
  db.prepare(`INSERT INTO settings (user_id, data, updated_at) VALUES (?, ?, ?)
    ON CONFLICT(user_id) DO UPDATE SET data = excluded.data, updated_at = excluded.updated_at`).run(userId, J(next), now);
  return { ok: true, settings: next };
}

/* ── enrolment ────────────────────────────────────────────────────────────── */

function enroll(db, userId, courseId, now = Date.now()) {
  if (!db.prepare('SELECT 1 FROM courses WHERE id = ?').get(courseId)) return null;
  db.prepare('INSERT OR IGNORE INTO enrollments (user_id, course_id, enrolled_at) VALUES (?, ?, ?)').run(userId, courseId, now);
  return db.prepare('SELECT course_id, enrolled_at FROM enrollments WHERE user_id = ? AND course_id = ?').get(userId, courseId);
}

function unenroll(db, userId, courseId) {
  return db.prepare('DELETE FROM enrollments WHERE user_id = ? AND course_id = ?').run(userId, courseId).changes > 0;
}

/* ── state ────────────────────────────────────────────────────────────────── */

const toState = (r) => r && ({
  state: r.state, variantsOk: P(r.variants_ok, []), streak: r.streak,
  stability: r.stability, difficulty: r.difficulty, reps: r.reps, lapses: r.lapses,
  lastReviewAt: r.last_review_at, dueAt: r.due_at,
});

function writeState(db, userId, facetId, s, now) {
  db.prepare(`INSERT INTO facet_state (user_id, facet_id, state, variants_ok, streak, stability, difficulty, reps, lapses,
      last_review_at, due_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
    ON CONFLICT(user_id, facet_id) DO UPDATE SET state=excluded.state, variants_ok=excluded.variants_ok, streak=excluded.streak,
      stability=excluded.stability, difficulty=excluded.difficulty, reps=excluded.reps, lapses=excluded.lapses,
      last_review_at=excluded.last_review_at, due_at=excluded.due_at, updated_at=excluded.updated_at`)
    .run(userId, facetId, s.state, J(s.variantsOk), s.streak, s.stability, s.difficulty, s.reps, s.lapses, s.lastReviewAt, s.dueAt, now);
}

/** Facet states for a course, for sync. `since` (epoch ms) returns only rows changed after it. */
function courseState(db, userId, courseId, since = 0) {
  const rows = db.prepare(`SELECT s.* FROM facet_state s JOIN facets f ON f.id = s.facet_id JOIN items i ON i.id = f.item_id
    WHERE s.user_id = ? AND i.course_id = ? AND s.updated_at > ? ORDER BY s.facet_id`).all(userId, courseId, since);
  return rows.map((r) => ({ facet: r.facet_id, ...toState(r), level: M.levelOf(toState(r)), updatedAt: r.updated_at }));
}

/** Counts by level across a course, for a progress screen. */
function courseProgress(db, userId, courseId, now = Date.now()) {
  const total = db.prepare(`SELECT COUNT(*) AS n FROM facets f JOIN items i ON i.id = f.item_id
    WHERE i.course_id = ? AND f.retired = 0`).get(courseId).n;
  const levels = { new: total, learning: 0, review: 0, mastered: 0 };
  let due = 0;
  for (const s of courseState(db, userId, courseId)) {
    levels.new -= 1;
    levels[s.level] += 1;
    if ((s.state === 'review' || s.state === 'relearning') && s.dueAt <= now) due += 1;
  }
  return { total, levels, due };
}

/* ── answers ──────────────────────────────────────────────────────────────── */

const MAX_BATCH = 500;
const EARLIEST = Date.UTC(2020, 0, 1);
const SKEW_MS = 5 * 60 * 1000;

function toMs(v) {
  if (typeof v === 'number' && Number.isFinite(v)) return Math.round(v);
  if (typeof v === 'string') { const t = Date.parse(v); return Number.isFinite(t) ? t : NaN; }
  return NaN;
}

/**
 * Record a batch of answers. Each: { id, facet, exercise?, device?, at, grade?, correct?,
 * score?, response?, ms? }. Idempotent by id. Returns per-answer results and the new
 * state of every facet touched.
 */
function recordReviews(db, userId, batch, now = Date.now()) {
  if (!Array.isArray(batch) || !batch.length) return { ok: false, errors: ['reviews must be a non-empty list'] };
  if (batch.length > MAX_BATCH) return { ok: false, errors: [`at most ${MAX_BATCH} reviews per request`] };

  const facetQ = db.prepare('SELECT id FROM facets WHERE id = ?');
  const exQ = db.prepare('SELECT id, facet_id, kind, prompt, answer FROM exercises WHERE id = ?');
  const errors = [];
  const rows = [];
  batch.forEach((r, i) => {
    const at = `reviews[${i}]`;
    if (!r || typeof r !== 'object') return errors.push(`${at} must be an object`);
    if (typeof r.id !== 'string' || !r.id.trim() || r.id.length > 200) return errors.push(`${at}.id must be a string up to 200 characters (a UUID from the device)`);
    if (typeof r.facet !== 'string' || !facetQ.get(r.facet)) return errors.push(`${at}.facet ${JSON.stringify(r.facet)} is not a known facet`);
    let ex = null;
    if (r.exercise != null) {
      ex = exQ.get(r.exercise);
      if (!ex || ex.facet_id !== r.facet) return errors.push(`${at}.exercise ${JSON.stringify(r.exercise)} is not an exercise of ${r.facet}`);
    }
    const t = toMs(r.at);
    if (!Number.isFinite(t) || t < EARLIEST || t > now + SKEW_MS) return errors.push(`${at}.at must be a time no later than now`);
    if (r.grade != null && !(Number.isInteger(r.grade) && r.grade >= 1 && r.grade <= 4)) return errors.push(`${at}.grade must be 1 to 4`);
    if (r.score != null && !(typeof r.score === 'number' && r.score >= 0 && r.score <= 1)) return errors.push(`${at}.score must be 0 to 1`);
    if (r.device != null && (typeof r.device !== 'string' || r.device.length > 100)) return errors.push(`${at}.device must be a short string`);

    // The server checks what it can. A device's own verdict stands only for kinds the
    // server cannot check (handwriting, speech, pitch, self-graded flashcards).
    let correct; let score = r.score ?? null; let grade;
    const verdict = ex ? gradeResponse({ kind: ex.kind, prompt: P(ex.prompt, {}), answer: P(ex.answer, null) }, r.response) : null;
    if (verdict) {
      correct = verdict.correct;
      score = verdict.score;
      grade = r.grade != null && (r.grade >= 2) === correct ? r.grade : M.gradeOf({ correct });
    } else if (ex && getKind(ex.kind)?.gradedBy === 'server' && r.response == null && r.grade == null && r.correct == null) {
      return errors.push(`${at}: a ${ex.kind} answer needs its response (or the device's grade)`);
    } else {
      grade = M.gradeOf({ grade: r.grade, score: r.score, correct: r.correct });
      correct = grade >= 2;
    }
    rows.push({ id: r.id.trim(), facet: r.facet, exercise: ex ? ex.id : null, device: r.device ?? null,
      grade, correct, score, ms: Number.isInteger(r.ms) && r.ms >= 0 ? r.ms : null, at: t });
  });
  if (errors.length) return { ok: false, errors };

  const insert = db.prepare(`INSERT OR IGNORE INTO reviews (user_id, id, facet_id, exercise_id, device_id, grade, correct, score, ms, answered_at, received_at)
    VALUES (?,?,?,?,?,?,?,?,?,?,?)`);
  const stateQ = db.prepare('SELECT * FROM facet_state WHERE user_id = ? AND facet_id = ?');
  const variantsQ = db.prepare('SELECT COUNT(*) AS n FROM exercises WHERE facet_id = ? AND retired = 0');
  const logQ = db.prepare('SELECT id, exercise_id, grade, answered_at FROM reviews WHERE user_id = ? AND facet_id = ? ORDER BY answered_at, id');

  const results = [];
  const touched = new Map(); // facet → [new rows]
  const run = db.transaction(() => {
    for (const r of rows) {
      const fresh = insert.run(userId, r.id, r.facet, r.exercise, r.device, r.grade, r.correct ? 1 : 0, r.score, r.ms, r.at, now).changes > 0;
      results.push({ id: r.id, facet: r.facet, duplicate: !fresh, grade: r.grade, correct: r.correct, score: r.score });
      if (!fresh) continue;
      if (!touched.has(r.facet)) touched.set(r.facet, []);
      touched.get(r.facet).push(r);
    }
    const states = {};
    for (const [facetId, added] of touched) {
      const facet = { variantCount: variantsQ.get(facetId).n };
      const prev = toState(stateQ.get(userId, facetId));
      added.sort((a, b) => a.at - b.at || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
      let next;
      if (!prev || prev.lastReviewAt == null || added[0].at >= prev.lastReviewAt) {
        next = added.reduce((s, a) => M.applyReview(s, { at: a.at, exerciseId: a.exercise, grade: a.grade }, facet), prev || M.newState());
      } else {
        next = M.replay(logQ.all(userId, facetId).map((x) => ({ id: x.id, at: x.answered_at, exerciseId: x.exercise_id, grade: x.grade })), facet);
      }
      writeState(db, userId, facetId, next, now);
      states[facetId] = { ...next, level: M.levelOf(next) };
    }
    return states;
  });
  const states = run();
  return { ok: true, results, states };
}

/* ── lessons ──────────────────────────────────────────────────────────────── */

/** Engine input for one learner and course: the facets in course order, their
 *  exercises, their state, and the item prerequisites. The watch builds the very
 *  same structure from its offline pack (order = item index × 1000 + facet index). */
function engineInput(db, userId, courseId) {
  const facets = db.prepare(`SELECT f.id, f.item_id, f.requires, f.position AS fpos, i.position AS ipos
    FROM facets f JOIN items i ON i.id = f.item_id WHERE i.course_id = ? AND f.retired = 0 AND i.retired = 0
    ORDER BY i.position, f.position`).all(courseId);
  const exercises = db.prepare(`SELECT e.id, e.facet_id, e.kind FROM exercises e JOIN facets f ON f.id = e.facet_id
    JOIN items i ON i.id = f.item_id WHERE i.course_id = ? AND e.retired = 0 ORDER BY e.position`).all(courseId);
  const states = new Map(db.prepare(`SELECT s.* FROM facet_state s JOIN facets f ON f.id = s.facet_id JOIN items i ON i.id = f.item_id
    WHERE s.user_id = ? AND i.course_id = ?`).all(userId, courseId).map((r) => [r.facet_id, toState(r)]));
  const req = {};
  for (const r of db.prepare(`SELECT r.item_id, r.requires_id FROM item_requires r JOIN items i ON i.id = r.item_id
    JOIN items q ON q.id = r.requires_id WHERE i.course_id = ? AND q.retired = 0`).all(courseId)) {
    (req[r.item_id] ||= []).push(r.requires_id);
  }
  const exBy = new Map();
  for (const e of exercises) { if (!exBy.has(e.facet_id)) exBy.set(e.facet_id, []); exBy.get(e.facet_id).push({ id: e.id, kind: e.kind }); }
  return {
    facets: facets.map((f) => ({
      id: f.id, itemId: f.item_id, order: f.ipos * 1000 + f.fpos, requires: P(f.requires, []),
      exercises: exBy.get(f.id) || [], state: states.get(f.id) || null,
    })),
    itemRequires: req,
  };
}

/** Facets first seen today, in the learner's time zone, to honour newPerDay. */
function newToday(db, userId, courseId, timeZone, now) {
  const day = (t) => new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(t));
  const today = day(now);
  const firsts = db.prepare(`SELECT MIN(r.answered_at) AS first FROM reviews r JOIN facets f ON f.id = r.facet_id
    JOIN items i ON i.id = f.item_id WHERE r.user_id = ? AND i.course_id = ? GROUP BY r.facet_id HAVING first > ?`)
    .all(userId, courseId, now - 36 * 3600 * 1000);
  return firsts.filter((r) => day(r.first) === today).length;
}

/**
 * The next lesson. Cards carry the exercise itself; for kinds the server grades, the
 * answer is left out (send the response back and the server checks it), and for kinds
 * a device grades, the answer comes along (the device needs it to grade).
 */
function nextLesson(db, userId, courseId, { kinds, size, newLimit, now = Date.now() } = {}) {
  const settings = getSettings(db, userId);
  const room = Math.max(0, settings.newPerDay - newToday(db, userId, courseId, settings.timeZone, now));
  const input = engineInput(db, userId, courseId);
  const { cards, counts } = S.buildSession({
    now, ...input, kinds,
    size: size ?? settings.lessonSize,
    newLimit: Math.min(newLimit ?? room, room),
  });
  const exQ = db.prepare(`SELECT e.id, e.kind, e.prompt, e.answer, f.name AS facet_name, i.id AS item_id, i.kind AS item_kind, i.title, i.payload
    FROM exercises e JOIN facets f ON f.id = e.facet_id JOIN items i ON i.id = f.item_id WHERE e.id = ?`);
  return {
    course: courseId,
    counts: { ...counts, newToday: settings.newPerDay - room, newPerDay: settings.newPerDay },
    cards: cards.map((c) => {
      const e = exQ.get(c.exerciseId);
      const k = getKind(e.kind);
      return {
        facet: c.facetId, exercise: e.id, kind: e.kind, reason: c.reason,
        item: { id: e.item_id, kind: e.item_kind, title: e.title, payload: P(e.payload, {}) },
        facetName: e.facet_name,
        prompt: P(e.prompt, {}),
        ...(k.gradedBy === 'device' ? { answer: P(e.answer, null) } : { choices: publicChoices(e.kind, P(e.answer, {})) }),
      };
    }),
  };
}

/** What a server-graded card must show without giving the answer away: the options
 *  of a multiple choice, the shuffled steps of an ordering, the two columns of a match,
 *  the gapped text of a cloze. */
function publicChoices(kind, answer) {
  if (kind === 'mcq') return answer.choices;
  // Steps and right-hand terms go out shuffled, each with its index, and come back as
  // indices. (Self-study: a learner who reads the JSON can cheat, and only themselves.)
  if (kind === 'order') return shuffle(answer.items.map((text, i) => ({ i, text })));
  if (kind === 'match') return { left: answer.pairs.map((p) => p[0]), right: shuffle(answer.pairs.map((p, i) => ({ i, text: p[1] }))) };
  if (kind === 'cloze') return { text: answer.text };
  if (kind === 'expr') return { vars: answer.vars || ['x'] };
  if (kind === 'numeric') return answer.unit ? { unit: answer.unit } : undefined;
  return undefined;
}

function shuffle(list) {
  const a = [...list];
  for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
  return a;
}

/* ── devices ──────────────────────────────────────────────────────────────── */

function registerDevice(db, userId, { id, name, kinds }, now = Date.now()) {
  const errs = [];
  if (typeof id !== 'string' || !/^[A-Za-z0-9._:-]{1,100}$/.test(id)) errs.push('id must be 1 to 100 letters, digits or ._:-');
  if (name != null && (typeof name !== 'string' || name.length > 100)) errs.push('name must be under 100 characters');
  if (kinds != null && !(Array.isArray(kinds) && kinds.every((k) => getKind(k)))) errs.push('kinds must list known exercise kinds');
  if (errs.length) return { ok: false, errors: errs };
  db.prepare(`INSERT INTO devices (user_id, id, name, kinds, last_seen) VALUES (?,?,?,?,?)
    ON CONFLICT(user_id, id) DO UPDATE SET name = COALESCE(excluded.name, devices.name), kinds = excluded.kinds, last_seen = excluded.last_seen`)
    .run(userId, id, name ?? null, J(kinds || []), now);
  return { ok: true, device: { id, name: name ?? null, kinds: kinds || [], lastSeen: now } };
}

module.exports = {
  DEFAULT_SETTINGS, checkSettings, getSettings, patchSettings,
  enroll, unenroll, courseState, courseProgress,
  recordReviews, engineInput, nextLesson, newToday, registerDevice,
};
