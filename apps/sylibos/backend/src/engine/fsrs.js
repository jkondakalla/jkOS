'use strict';
// fsrs.js — the FSRS-5 memory model, the scheduler half of the SylibOS engine.
//
// Pure functions over numbers, no clock and no I/O, so the same file can be mirrored
// line for line in Kotlin (native/tonearm/lessons-core) and both sides held to one case
// file (native/sylibos-engine-cases.json). Change a formula here and the Kotlin twin
// must change with it, or the shared cases fail on one side.
//
// Grades are FSRS's four: 1 Again, 2 Hard, 3 Good, 4 Easy. Stability S is in days (the
// interval at which recall probability falls to 90%), difficulty D is 1..10.
// Weights are the published FSRS-5 defaults. A per-user fit can replace them later
// without touching any caller: every function takes `w` last and defaults it.

const DEFAULT_W = Object.freeze([
  0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192,
  1.01925, 1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621,
]);
const DECAY = -0.5;
const FACTOR = 19 / 81; // chosen so that R(S, S) = 0.9
const DAY_MS = 86400000;
const MAX_INTERVAL_DAYS = 36500;

const clamp = (x, lo, hi) => Math.min(hi, Math.max(lo, x));

/** Probability of recall after `elapsedDays` with stability `s`. */
function retrievability(elapsedDays, s) {
  return Math.pow(1 + (FACTOR * Math.max(0, elapsedDays)) / s, DECAY);
}

/** Days until recall probability falls to `desired` (0.9 gives back `s`). */
function intervalDays(s, desired = 0.9) {
  const raw = (s / FACTOR) * (Math.pow(desired, 1 / DECAY) - 1);
  return clamp(Math.round(raw), 1, MAX_INTERVAL_DAYS);
}

function initStability(g, w = DEFAULT_W) {
  return Math.max(w[g - 1], 0.1);
}

function initDifficulty(g, w = DEFAULT_W) {
  return clamp(w[4] - Math.exp(w[5] * (g - 1)) + 1, 1, 10);
}

/** FSRS-5 difficulty update: linear damping toward 10, then mean reversion to D0(Easy). */
function nextDifficulty(d, g, w = DEFAULT_W) {
  const delta = -w[6] * (g - 3);
  const damped = d + (delta * (10 - d)) / 9;
  const d0Easy = w[4] - Math.exp(w[5] * 3) + 1; // unclamped, as in the reference
  return clamp(w[7] * d0Easy + (1 - w[7]) * damped, 1, 10);
}

function recallStability(d, s, r, g, w = DEFAULT_W) {
  const hard = g === 2 ? w[15] : 1;
  const easy = g === 4 ? w[16] : 1;
  return s * (Math.exp(w[8]) * (11 - d) * Math.pow(s, -w[9]) * (Math.exp(w[10] * (1 - r)) - 1) * hard * easy + 1);
}

function forgetStability(d, s, r, w = DEFAULT_W) {
  const sf = w[11] * Math.pow(d, -w[12]) * (Math.pow(s + 1, w[13]) - 1) * Math.exp(w[14] * (1 - r));
  return Math.min(sf, s);
}

/** A second look on the same day (FSRS-5): stability moves by grade, no decay term. */
function shortTermStability(s, g, w = DEFAULT_W) {
  return s * Math.exp(w[17] * (g - 3 + w[18]));
}

module.exports = {
  DEFAULT_W, DECAY, FACTOR, DAY_MS, MAX_INTERVAL_DAYS,
  retrievability, intervalDays, initStability, initDifficulty, nextDifficulty,
  recallStability, forgetStability, shortTermStability,
};
