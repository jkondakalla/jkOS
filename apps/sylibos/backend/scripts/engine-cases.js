#!/usr/bin/env node
'use strict';
// engine-cases.js — write (or check) native/sylibos-engine-cases.json, the one case
// file both engines answer to: this JavaScript engine (server, web) and its Kotlin twin
// (native/tonearm/lessons-core, which the watch runs offline). Same inputs, same
// outputs, or one side's tests fail.
//
//   node scripts/engine-cases.js           check the committed file matches this engine
//   node scripts/engine-cases.js --write   regenerate it (then run the Kotlin tests)
//
// The scenarios are fixed below; the expected values are whatever the JS engine says.
// So a change to the JS engine shows up as a diff in the case file, and the Kotlin
// tests then fail until the twin changes the same way. The JS smoke (test/engine.smoke.mjs)
// separately holds the engine to hand-checked facts, so this file is not circular.
const fs = require('fs');
const path = require('path');
const { fsrs: F, mastery: M, session: S } = require('../src/engine');
const { KINDS } = require('../src/kinds');

const OUT = path.join(__dirname, '..', '..', '..', '..', 'native', 'sylibos-engine-cases.json');
const DAY = F.DAY_MS;
const T0 = Date.UTC(2026, 11, 1, 9, 0, 0); // 2026-12-01 09:00 UTC
const r6 = (x) => (x == null ? null : Math.round(x * 1e6) / 1e6);
const snap = (s) => ({ ...s, stability: r6(s.stability), difficulty: r6(s.difficulty) });

/* ── FSRS functions over a grid ─────────────────────────────────────────── */
const fsrs = [];
for (const g of [1, 2, 3, 4]) {
  fsrs.push({ fn: 'initStability', args: [g], expect: r6(F.initStability(g)) });
  fsrs.push({ fn: 'initDifficulty', args: [g], expect: r6(F.initDifficulty(g)) });
  for (const d of [1, 5.5, 9.3]) fsrs.push({ fn: 'nextDifficulty', args: [d, g], expect: r6(F.nextDifficulty(d, g)) });
  for (const s of [0.4, 3.2, 40]) fsrs.push({ fn: 'shortTermStability', args: [s, g], expect: r6(F.shortTermStability(s, g)) });
}
for (const [d, s, r] of [[5, 3, 0.9], [2, 10, 0.75], [8.5, 1.2, 0.95], [6, 100, 0.6]]) {
  for (const g of [2, 3, 4]) fsrs.push({ fn: 'recallStability', args: [d, s, r, g], expect: r6(F.recallStability(d, s, r, g)) });
  fsrs.push({ fn: 'forgetStability', args: [d, s, r], expect: r6(F.forgetStability(d, s, r)) });
}
for (const [t, s] of [[0, 1], [1, 1], [3, 3], [10, 2.5], [100, 30]]) fsrs.push({ fn: 'retrievability', args: [t, s], expect: r6(F.retrievability(t, s)) });
for (const s of [0.1, 0.4, 1, 3.17, 15.7, 50000]) fsrs.push({ fn: 'intervalDays', args: [s], expect: F.intervalDays(s) });

/* ── mastery scenarios ──────────────────────────────────────────────────── */
const ans = (dayOffset, exerciseId, grade, minutes = 0) => ({ at: T0 + dayOffset * DAY + minutes * 60000, exerciseId, grade });
const scenarios = [
  { name: 'two variants then graduate', facet: { variantCount: 2 },
    answers: [ans(0, 'a', 3), ans(0, 'a', 3, 1), ans(0, 'b', 3, 2), ans(3, 'a', 3), ans(15, 'b', 4)] },
  { name: 'miss while learning resets', facet: { variantCount: 3 },
    answers: [ans(0, 'a', 3), ans(0, 'b', 1, 1), ans(0, 'c', 3, 2), ans(0, 'a', 2, 3)] },
  { name: 'single variant needs two in a row', facet: { variantCount: 1 },
    answers: [ans(0, 'only', 3), ans(0, 'only', 3, 1), ans(2, 'only', 3)] },
  { name: 'lapse, relearn, recover', facet: { variantCount: 2 },
    answers: [ans(0, 'a', 3), ans(0, 'b', 3, 1), ans(4, 'a', 1), ans(4, 'b', 1, 2), ans(4, 'a', 3, 5), ans(9, 'b', 3)] },
  { name: 'same-day second look', facet: { variantCount: 2 },
    answers: [ans(0, 'a', 4), ans(0, 'b', 4, 1), ans(0, 'a', 2, 30), ans(0, 'b', 1, 40)] },
  { name: 'easy and hard on review', facet: { variantCount: 2 },
    answers: [ans(0, 'a', 3), ans(0, 'b', 3, 1), ans(3, 'a', 2), ans(7, 'b', 4), ans(40, 'a', 3)] },
];
const mastery = scenarios.map((sc) => {
  const expect = [];
  let s = M.newState();
  for (const a of sc.answers) { s = M.applyReview(s, a, sc.facet); expect.push({ ...snap(s), level: M.levelOf(s) }); }
  return { ...sc, expect };
});

/* ── grade mapping and the one server-checkable kind the watch shows ────── */
const gradeOf = [
  { input: { grade: 4 } }, { input: { grade: 2, correct: false } }, { input: { score: 0.9 } },
  { input: { score: 0.7 } }, { input: { score: 0.2 } }, { input: { correct: true } }, { input: { correct: false } }, { input: {} },
].map((c) => ({ ...c, expect: M.gradeOf(c.input) }));
const mcqSpec = { answer: { choices: ['A', 'B', 'C', 'D'], correct: 2 } };
const mcqMulti = { answer: { choices: ['A', 'B', 'C'], correct: [0, 2] } };
const mcq = [
  { spec: mcqSpec, response: { choice: 2 } }, { spec: mcqSpec, response: { choice: 1 } }, { spec: mcqSpec, response: {} },
  { spec: mcqMulti, response: { choice: [2, 0] } }, { spec: mcqMulti, response: { choice: [0] } },
].map((c) => ({ ...c, expect: KINDS.mcq.grade(c.spec, c.response) }));

/* ── lesson building ────────────────────────────────────────────────────── */
const st = (over) => ({ ...M.newState(), ...over });
const ex = (id, kinds) => kinds.map((k, i) => ({ id: `${id}.${k}${i}`, kind: k }));
const now = T0 + 10 * DAY;
const baseFacets = [
  { id: 'f1', itemId: 'i1', order: 0, exercises: ex('f1', ['mcq', 'ink']),
    state: st({ state: 'review', stability: 2, difficulty: 5, reps: 3, lastReviewAt: now - 6 * DAY, dueAt: now - 4 * DAY, variantsOk: ['f1.mcq0', 'f1.ink1'], streak: 3 }) },
  { id: 'f2', itemId: 'i2', order: 1000, exercises: ex('f2', ['mcq']),
    state: st({ state: 'review', stability: 20, difficulty: 4, reps: 4, lastReviewAt: now - 21 * DAY, dueAt: now - DAY, variantsOk: ['f2.mcq0'], streak: 4 }) },
  { id: 'f3', itemId: 'i3', order: 2000, exercises: ex('f3', ['mcq', 'speech']),
    state: st({ state: 'learning', reps: 1, streak: 1, lastReviewAt: now - 3600000, dueAt: now - 3600000, variantsOk: ['f3.mcq0'] }) },
  { id: 'f4', itemId: 'i4', order: 3000, exercises: ex('f4', ['mcq', 'tone']), state: null },
  { id: 'f5', itemId: 'i5', order: 4000, exercises: ex('f5', ['typed']), state: null },
  { id: 'f6', itemId: 'i6', order: 5000, exercises: ex('f6', ['mcq']), state: null },
  { id: 'f6w', itemId: 'i6', order: 5001, requires: ['f6'], exercises: ex('f6w', ['ink']), state: null },
  { id: 'f7', itemId: 'i7', order: 6000, exercises: ex('f7', ['mcq']), state: null },
  { id: 'f8', itemId: 'i8', order: 7000, exercises: ex('f8', ['mcq']),
    state: st({ state: 'relearning', stability: 1.1, difficulty: 7, reps: 6, lapses: 1, lastReviewAt: now - 600000, dueAt: now - 600000, variantsOk: ['f8.mcq0'] }) },
  { id: 'f9', itemId: 'i9', order: 8000, exercises: ex('f9', ['mcq']),
    state: st({ state: 'review', stability: 30, difficulty: 3, reps: 5, lastReviewAt: now - 2 * DAY, dueAt: now + 28 * DAY, variantsOk: ['f9.mcq0'], streak: 5 }) },
];
const sessions = [
  { name: 'watch kinds, defaults', input: { now, facets: baseFacets, itemRequires: { i7: ['i9'] }, kinds: ['mcq', 'ink', 'speech', 'tone', 'flash'] } },
  { name: 'all kinds, small lesson', input: { now, facets: baseFacets, itemRequires: { i7: ['i9'] }, size: 4, newLimit: 2 } },
  { name: 'no new allowed', input: { now, facets: baseFacets, itemRequires: { i7: ['i5'] }, kinds: ['mcq'], newLimit: 0 } },
  { name: 'ink only', input: { now, facets: baseFacets, kinds: ['ink'] } },
].map((c) => ({ ...c, expect: S.buildSession(c.input) }));

const doc = {
  about: 'Shared cases for the SylibOS engine (JS: apps/sylibos/backend/src/engine, Kotlin: native/tonearm/lessons-core). '
    + 'Generated by apps/sylibos/backend/scripts/engine-cases.js; do not edit by hand. Numbers are rounded to 6 decimals.',
  dayMs: DAY,
  fsrs, mastery, gradeOf, mcq, sessions,
};
const text = JSON.stringify(doc, null, 1) + '\n';

if (process.argv.includes('--write')) {
  fs.writeFileSync(OUT, text);
  console.log(`✓ wrote ${path.relative(process.cwd(), OUT)} (${fsrs.length} fsrs, ${mastery.length} mastery, ${sessions.length} session cases)`);
} else {
  const cur = fs.existsSync(OUT) ? fs.readFileSync(OUT, 'utf8') : '';
  if (cur !== text) {
    console.error('✗ native/sylibos-engine-cases.json is stale: the JS engine now answers differently.');
    console.error('  Run `node apps/sylibos/backend/scripts/engine-cases.js --write`, then make the Kotlin twin pass.');
    process.exit(1);
  }
  console.log('✓ engine case file matches the JS engine');
}
