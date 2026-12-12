'use strict';
// mastery.js — how one facet of one item moves from new to known.
//
// A FACET is the unit of memory: the meaning of a word, how a character is written,
// the definition of "placement" in AML, the power rule in calculus. The core never
// knows which; it sees a facet id, its exercise variants and the answers.
//
// The rule, in two halves:
//   1. LEARNING. A facet graduates after two correct answers in a row, on two
//      DIFFERENT exercise variants when it has two or more. Answering the same
//      multiple choice twice proves recognition of that one screen, not the fact.
//      A wrong answer starts the count over.
//   2. REVIEW. After graduating, FSRS-5 schedules it (./fsrs.js). A lapse (Again)
//      sends it to RELEARNING; one correct answer puts it back on the schedule with
//      the reduced stability FSRS computed.
//
// Pure: state in, state out, times as epoch milliseconds. Mirrored in Kotlin and held
// to native/sylibos-engine-cases.json together with fsrs.js.

const F = require('./fsrs');

const REQUIRED_STREAK = 2;
const REQUIRED_VARIANTS = 2;
const MASTERED_STABILITY_DAYS = 21;

const STATES = Object.freeze(['new', 'learning', 'review', 'relearning']);

function newState() {
  return {
    state: 'new', variantsOk: [], streak: 0,
    stability: null, difficulty: null, reps: 0, lapses: 0,
    lastReviewAt: null, dueAt: null,
  };
}

/** One answer's FSRS grade. An explicit grade wins; then a 0..1 score (device-graded
 *  kinds like handwriting or tone send one); then plain right or wrong. */
function gradeOf({ grade, score, correct } = {}) {
  if (Number.isInteger(grade) && grade >= 1 && grade <= 4) return grade;
  if (typeof score === 'number' && Number.isFinite(score)) {
    if (score >= 0.85) return 3;
    if (score >= 0.6) return 2;
    return 1;
  }
  return correct ? 3 : 1;
}

/** Variants needed to graduate: two, or every variant when a facet has fewer. */
function variantsNeeded(variantCount) {
  return Math.max(1, Math.min(REQUIRED_VARIANTS, variantCount | 0));
}

/**
 * Apply one answer.
 * @param {object} prev      a state from newState() or an earlier applyReview
 * @param {object} answer    { at, exerciseId, grade }  (grade 1..4)
 * @param {object} facet     { variantCount }
 */
function applyReview(prev, answer, facet) {
  const s = { ...(prev || newState()), variantsOk: [...((prev && prev.variantsOk) || [])] };
  const { at, exerciseId } = answer;
  const g = answer.grade;
  const ok = g >= 2;
  s.reps += 1;

  if (s.state === 'new' || s.state === 'learning') {
    s.state = 'learning';
    if (!ok) {
      s.streak = 0;
      s.variantsOk = [];
    } else {
      s.streak += 1;
      if (exerciseId != null && !s.variantsOk.includes(exerciseId)) s.variantsOk.push(exerciseId);
      s.variantsOk.sort();
      if (s.streak >= REQUIRED_STREAK && s.variantsOk.length >= variantsNeeded(facet.variantCount)) {
        s.state = 'review';
        s.stability = F.initStability(g);
        s.difficulty = F.initDifficulty(g);
      }
    }
    s.lastReviewAt = at;
    s.dueAt = s.state === 'review' ? at + F.intervalDays(s.stability) * F.DAY_MS : at;
    return s;
  }

  // review or relearning: FSRS owns the numbers
  const elapsedDays = (at - s.lastReviewAt) / F.DAY_MS;
  const r = F.retrievability(elapsedDays, s.stability);
  const d0 = s.difficulty;
  if (s.state === 'relearning') {
    if (ok) {
      s.state = 'review';
      s.difficulty = F.nextDifficulty(d0, g);
    }
    // a miss while relearning changes nothing but the time: try again in the session
  } else if (elapsedDays < 1) {
    s.stability = F.shortTermStability(s.stability, g);
    s.difficulty = F.nextDifficulty(d0, g);
    if (!ok) { s.state = 'relearning'; s.lapses += 1; }
  } else if (!ok) {
    s.stability = F.forgetStability(d0, s.stability, r);
    s.difficulty = F.nextDifficulty(d0, g);
    s.state = 'relearning';
    s.lapses += 1;
  } else {
    s.stability = F.recallStability(d0, s.stability, r, g);
    s.difficulty = F.nextDifficulty(d0, g);
  }
  s.streak = ok ? s.streak + 1 : 0;
  s.lastReviewAt = at;
  s.dueAt = s.state === 'review' ? at + F.intervalDays(s.stability) * F.DAY_MS : at;
  return s;
}

/** The label a person sees. "mastered" is a reading of the numbers, not a state, and a
 *  facet being relearned after a lapse reads as learning again, because it is. */
function levelOf(s) {
  if (!s || s.state === 'new') return 'new';
  if (s.state === 'learning' || s.state === 'relearning') return 'learning';
  if (s.state === 'review' && s.stability >= MASTERED_STABILITY_DAYS) return 'mastered';
  return 'review';
}

/** Has this facet ever graduated? (What unlocks items that depend on it.) */
function graduated(s) {
  return !!s && (s.state === 'review' || s.state === 'relearning');
}

/** Replay a facet's answers in order, from nothing. The server's state table is a cache
 *  of exactly this, so a lost or corrupt row is rebuilt from the review log. */
function replay(answers, facet) {
  return [...answers]
    .sort((a, b) => a.at - b.at || (String(a.id) < String(b.id) ? -1 : String(a.id) > String(b.id) ? 1 : 0))
    .reduce((st, a) => applyReview(st, a, facet), newState());
}

module.exports = {
  REQUIRED_STREAK, REQUIRED_VARIANTS, MASTERED_STABILITY_DAYS, STATES,
  newState, gradeOf, variantsNeeded, applyReview, levelOf, graduated, replay,
};
