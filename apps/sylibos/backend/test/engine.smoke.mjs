// engine.smoke.mjs — the SylibOS engine held to facts checked by hand, not to itself.
//
// The shared case file (native/sylibos-engine-cases.json) pins the JS and Kotlin engines
// to each other; that alone would let both drift together. So this smoke asserts what
// the engine must do regardless of its own output: FSRS's defining identities, the
// two-variant rule, replay agreeing with live application, and the lesson builder's
// ordering and filters. It ends by checking the committed case file is current.
//
//   node apps/sylibos/backend/test/engine.smoke.mjs
import { createRequire } from 'node:module';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const require = createRequire(import.meta.url);
const { fsrs: F, mastery: M, session: S } = require('../src/engine');
const E = require('../src/kinds/expr');
const K = require('../src/kinds');
const HERE = dirname(fileURLToPath(import.meta.url));

let pass = 0, fail = 0;
const ok = (c, m) => { if (c) pass++; else { fail++; console.error('  ✗ ' + m); } };
const near = (a, b, eps = 1e-9) => Math.abs(a - b) <= eps;
const DAY = F.DAY_MS;
const T0 = Date.UTC(2026, 11, 1, 9);

/* ── FSRS identities ───────────────────────────────────────────────────── */
for (const g of [1, 2, 3, 4]) ok(F.initStability(g) === F.DEFAULT_W[g - 1], `S0(${g}) is weight w[${g - 1}]`);
ok(near(F.retrievability(7, 7), 0.9), 'R(t = S) is 0.9: stability is the 90% interval');
ok(F.retrievability(0, 3) === 1, 'R(0) is 1');
ok(F.retrievability(10, 3) < F.retrievability(5, 3), 'R falls with time');
for (const s of [1, 3.2, 12, 80]) ok(F.intervalDays(s) === Math.round(s), `at 90% desired recall the interval is S (S=${s})`);
ok(F.intervalDays(0.01) === 1 && F.intervalDays(1e9) === F.MAX_INTERVAL_DAYS, 'intervals are clamped to 1 day .. 100 years');
ok(F.initDifficulty(1) > F.initDifficulty(3) && F.initDifficulty(3) > F.initDifficulty(4), 'Again starts harder than Good, Good harder than Easy');
ok(F.nextDifficulty(5, 1) > 5 && F.nextDifficulty(5, 4) < 5, 'Again raises difficulty, Easy lowers it');
ok(F.nextDifficulty(10, 1) <= 10 && F.nextDifficulty(1, 4) >= 1, 'difficulty stays within 1..10');
ok(F.recallStability(5, 10, 0.8, 4) > F.recallStability(5, 10, 0.8, 3) && F.recallStability(5, 10, 0.8, 3) > F.recallStability(5, 10, 0.8, 2),
  'on recall: Easy > Good > Hard for the new stability');
ok(F.recallStability(5, 10, 0.7, 3) > F.recallStability(5, 10, 0.95, 3), 'recalling something nearly forgotten grows stability more');
ok(F.forgetStability(5, 10, 0.8) <= 10, 'a lapse never raises stability');

/* ── mastery: the two-variant rule ─────────────────────────────────────── */
const play = (answers, facet) => answers.reduce((s, a) => M.applyReview(s, a, facet), M.newState());
const at = (d, min = 0) => T0 + d * DAY + min * 60000;
let s = play([{ at: at(0), exerciseId: 'a', grade: 3 }, { at: at(0, 1), exerciseId: 'a', grade: 3 }], { variantCount: 2 });
ok(s.state === 'learning', 'two right answers on the SAME variant do not graduate a facet that has two');
s = M.applyReview(s, { at: at(0, 2), exerciseId: 'b', grade: 3 }, { variantCount: 2 });
ok(s.state === 'review' && s.dueAt === at(0, 2) + F.intervalDays(F.initStability(3)) * DAY, 'a second variant right graduates it, scheduled by FSRS');
s = play([{ at: at(0), exerciseId: 'a', grade: 3 }, { at: at(0, 1), exerciseId: 'b', grade: 1 }, { at: at(0, 2), exerciseId: 'b', grade: 3 }], { variantCount: 2 });
ok(s.state === 'learning' && s.streak === 1 && s.variantsOk.join() === 'b', 'a miss while learning starts the count over');
s = play([{ at: at(0), exerciseId: 'only', grade: 3 }, { at: at(0, 1), exerciseId: 'only', grade: 3 }], { variantCount: 1 });
ok(s.state === 'review', 'a facet with one variant graduates on two right in a row');
s = play([{ at: at(0), exerciseId: 'a', grade: 3 }, { at: at(0, 1), exerciseId: 'b', grade: 3 }, { at: at(5), exerciseId: 'a', grade: 1 }], { variantCount: 2 });
ok(s.state === 'relearning' && s.lapses === 1 && s.dueAt === at(5), 'Again on review is a lapse, due again at once');
ok(M.levelOf(s) === 'learning', 'a relearning facet reads as learning');
const s2 = M.applyReview(s, { at: at(5, 3), exerciseId: 'b', grade: 3 }, { variantCount: 2 });
ok(s2.state === 'review' && s2.dueAt > at(5, 3), 'one right answer returns a relearning facet to the schedule');

/* replay is order-proof: answers that arrive shuffled rebuild the same state */
const log = [
  { id: 'r1', at: at(0), exerciseId: 'a', grade: 3 }, { id: 'r2', at: at(0, 1), exerciseId: 'b', grade: 3 },
  { id: 'r3', at: at(3), exerciseId: 'a', grade: 2 }, { id: 'r4', at: at(9), exerciseId: 'b', grade: 1 },
  { id: 'r5', at: at(9, 2), exerciseId: 'a', grade: 3 }, { id: 'r6', at: at(20), exerciseId: 'b', grade: 4 },
];
const live = play(log, { variantCount: 2 });
const shuffled = M.replay([log[4], log[1], log[5], log[0], log[3], log[2]], { variantCount: 2 });
ok(JSON.stringify(live) === JSON.stringify(shuffled), 'replaying a shuffled log gives the same state as live answers');

/* grade mapping */
ok(M.gradeOf({ grade: 4, correct: false }) === 4, 'an explicit grade wins');
ok(M.gradeOf({ score: 0.95 }) === 3 && M.gradeOf({ score: 0.7 }) === 2 && M.gradeOf({ score: 0.1 }) === 1, 'a device score maps to Good, Hard, Again');
ok(M.gradeOf({ correct: true }) === 3 && M.gradeOf({ correct: false }) === 1, 'right is Good, wrong is Again');

/* ── lesson builder ────────────────────────────────────────────────────── */
const now = at(10);
const st = (o) => ({ ...M.newState(), ...o });
const facets = [
  { id: 'due-old', itemId: 'A', order: 0, exercises: [{ id: 'x1', kind: 'mcq' }],
    state: st({ state: 'review', stability: 2, difficulty: 5, reps: 2, lastReviewAt: now - 8 * DAY, dueAt: now - 6 * DAY }) },
  { id: 'due-fresh', itemId: 'B', order: 1000, exercises: [{ id: 'x2', kind: 'mcq' }],
    state: st({ state: 'review', stability: 9, difficulty: 5, reps: 2, lastReviewAt: now - 9 * DAY, dueAt: now }) },
  { id: 'later', itemId: 'C', order: 2000, exercises: [{ id: 'x3', kind: 'mcq' }],
    state: st({ state: 'review', stability: 9, difficulty: 5, reps: 2, lastReviewAt: now, dueAt: now + 9 * DAY }) },
  { id: 'half', itemId: 'D', order: 3000, exercises: [{ id: 'x4a', kind: 'mcq' }, { id: 'x4b', kind: 'mcq' }],
    state: st({ state: 'learning', streak: 1, reps: 1, variantsOk: ['x4a'], lastReviewAt: now, dueAt: now }) },
  { id: 'new1', itemId: 'E', order: 4000, exercises: [{ id: 'x5', kind: 'mcq' }], state: null },
  { id: 'new-typed', itemId: 'F', order: 5000, exercises: [{ id: 'x6', kind: 'typed' }], state: null },
  { id: 'new-locked', itemId: 'G', order: 6000, exercises: [{ id: 'x7', kind: 'mcq' }], state: null },
  { id: 'new2', itemId: 'H', order: 7000, exercises: [{ id: 'x8', kind: 'mcq' }], state: null },
];
const L = S.buildSession({ now, facets, itemRequires: { G: ['E'] }, kinds: ['mcq'], size: 10, newLimit: 5 });
const ids = L.cards.map((c) => c.facetId);
ok(JSON.stringify(ids) === JSON.stringify(['due-old', 'due-fresh', 'half', 'new1', 'new2']),
  `due (most forgotten first), then learning, then new in course order (got ${ids})`);
ok(!ids.includes('later'), 'nothing that is not yet due');
ok(!ids.includes('new-typed'), 'nothing the device cannot show');
ok(!ids.includes('new-locked'), 'nothing whose prerequisite has not graduated');
ok(L.cards.find((c) => c.facetId === 'half').exerciseId === 'x4b', 'a learning facet gets the variant it has not yet answered right');
ok(S.buildSession({ now, facets, kinds: ['mcq'], newLimit: 1 }).cards.filter((c) => c.reason === 'new').length === 1, 'newLimit caps new facets');
ok(S.buildSession({ now, facets, kinds: ['mcq'], size: 2 }).cards.length === 2, 'size caps the lesson');

/* ── kinds: the formula checker is safe and right ──────────────────────── */
ok(E.equivalent('3x^2', '3*x*x').correct && E.equivalent('2cos(2x)', '2*cos(2*x)').correct, 'equivalent formulas pass');
ok(!E.equivalent('3x^2', '3x').correct && !E.equivalent('cos(x)', '-cos(x)').correct, 'different formulas fail');
ok(!E.equivalent('ln(x)', 'garbage(x)').correct, 'an unknown function is a wrong answer, not an error');
let threw = false; try { E.parse('constructor.constructor("x")()', ['x']); } catch { threw = true; }
ok(threw, 'nothing but arithmetic parses: no property access, no calls to arbitrary names');
ok(K.gradeResponse({ kind: 'numeric', answer: { value: 10000 } }, { value: '10,000' }).correct, 'numbers accept thousands separators');
ok(K.gradeResponse({ kind: 'typed', answer: { accept: ['nǐ hǎo'], ignoreMarks: true } }, { text: 'NI HAO' }).correct, 'typed answers can ignore case and accent marks');
ok(K.gradeResponse({ kind: 'ink', answer: { target: '人' } }, { strokes: [] }) === null, 'device-graded kinds are never graded by the server');

/* ── the shared case file is current ───────────────────────────────────── */
try {
  execFileSync(process.execPath, [join(HERE, '..', 'scripts', 'engine-cases.js')], { stdio: 'pipe' });
  ok(true, 'case file current');
} catch (e) {
  ok(false, `native/sylibos-engine-cases.json is stale — ${String(e.stderr || e.message).trim()}`);
}

console.log(`\nengine.smoke: ${pass} passed, ${fail} failed`);
process.exit(fail || !pass ? 1 : 0);
