'use strict';
// kinds — the exercise types, as plug-ins.
//
// The core schedules FACETS and stores EXERCISES; it never knows what a question looks
// like. Each kind here declares three things:
//   validate(spec)        what a pack must supply (`spec` = { prompt, answer }), so a
//                         bad pack fails at import, not on someone's wrist
//   grade(spec, response) right or wrong (plus a 0..1 score), for kinds the server
//                         can check; null for kinds only a device can check
//   gradedBy              'server' or 'device'
// A device-graded kind (handwriting, speech, pitch) sends its own 0..1 score with the
// review. Adding a subject never means touching this file; adding a NEW WAY OF ASKING
// does, and that is the point: e.g. an AML "spot the red flag" scenario is `mcq` with
// a long stem, and a calculus derivative is `expr`.
//
// Every kind's prompt may carry `media` (sha256 refs) and `text`; those are rendering
// concerns and not validated beyond shape.

const { equivalent, parse } = require('./expr');

const isObj = (v) => v && typeof v === 'object' && !Array.isArray(v);
const isStr = (v) => typeof v === 'string' && v.length > 0;
const errs = (...pairs) => pairs.filter(([bad]) => bad).map(([, msg]) => msg);

/** Light normalising for typed answers: Unicode NFKC, case, spacing, and optionally
 *  accent marks (so "nǐ hǎo" matches "ni hao" when a pack allows it). */
function normalize(s, { caseSensitive = false, ignoreMarks = false } = {}) {
  let t = String(s ?? '').normalize('NFKC').trim().replace(/\s+/g, ' ');
  if (!caseSensitive) t = t.toLowerCase();
  if (ignoreMarks) t = t.normalize('NFD').replace(/\p{M}+/gu, '').normalize('NFC');
  return t;
}

const deviceKind = (id, label, needs) => ({
  id, label, gradedBy: 'device',
  validate: ({ answer }) => errs(
    [!isObj(answer), `${id}: answer must be an object`],
    [isObj(answer) && !isStr(answer.target), `${id}: answer.target is required (${needs})`],
  ),
  grade: () => null,
});

const KINDS = {
  /* Pick one (or all) of several. The workhorse for recognition: a word's meaning, a
     regulation's threshold, which graph matches f'(x). */
  mcq: {
    id: 'mcq', label: 'Multiple choice', gradedBy: 'server',
    validate: ({ answer }) => {
      if (!isObj(answer) || !Array.isArray(answer.choices)) return ['mcq: answer.choices must be a list'];
      const n = answer.choices.length;
      const correct = Array.isArray(answer.correct) ? answer.correct : [answer.correct];
      return errs(
        [n < 2 || n > 8, 'mcq: needs 2 to 8 choices'],
        [!correct.length || correct.some((i) => !Number.isInteger(i) || i < 0 || i >= n), 'mcq: answer.correct must index the choices'],
      );
    },
    grade: ({ answer }, r) => {
      const want = new Set(Array.isArray(answer.correct) ? answer.correct : [answer.correct]);
      const got = new Set(Array.isArray(r?.choice) ? r.choice : [r?.choice]);
      const correct = want.size === got.size && [...want].every((i) => got.has(i));
      return { correct, score: correct ? 1 : 0 };
    },
  },

  /* Type the answer. A list of accepted spellings, normalised. */
  typed: {
    id: 'typed', label: 'Typed answer', gradedBy: 'server',
    validate: ({ answer }) => errs(
      [!isObj(answer) || !Array.isArray(answer.accept) || !answer.accept.length || !answer.accept.every(isStr), 'typed: answer.accept must be a list of strings'],
    ),
    grade: ({ answer }, r) => {
      const got = normalize(r?.text, answer);
      const correct = answer.accept.some((a) => normalize(a, answer) === got);
      return { correct, score: correct ? 1 : 0 };
    },
  },

  /* A number, within an absolute or relative tolerance. Present value, a limit, a
     reporting threshold. */
  numeric: {
    id: 'numeric', label: 'Number', gradedBy: 'server',
    validate: ({ answer }) => errs(
      [!isObj(answer) || typeof answer.value !== 'number' || !Number.isFinite(answer.value), 'numeric: answer.value must be a number'],
      [isObj(answer) && answer.tolerance != null && !(answer.tolerance >= 0), 'numeric: answer.tolerance must be >= 0'],
      [isObj(answer) && answer.relTolerance != null && !(answer.relTolerance >= 0), 'numeric: answer.relTolerance must be >= 0'],
    ),
    grade: ({ answer }, r) => {
      const v = typeof r?.value === 'number' ? r.value : Number(String(r?.value ?? '').replace(/[,\s]/g, ''));
      if (!Number.isFinite(v)) return { correct: false, score: 0 };
      const tol = Math.max(answer.tolerance ?? 0, (answer.relTolerance ?? 0) * Math.abs(answer.value), 1e-9);
      const correct = Math.abs(v - answer.value) <= tol;
      return { correct, score: correct ? 1 : 0 };
    },
  },

  /* A formula, checked by evaluating both at sample points (./expr.js). */
  expr: {
    id: 'expr', label: 'Expression', gradedBy: 'server',
    validate: ({ answer }) => {
      if (!isObj(answer) || !isStr(answer.expr)) return ['expr: answer.expr is required'];
      try { parse(answer.expr, answer.vars || ['x']); } catch (err) { return [`expr: answer.expr does not parse: ${err.message}`]; }
      return errs([answer.domain != null && !(Array.isArray(answer.domain) && answer.domain.length === 2 && answer.domain[0] < answer.domain[1]), 'expr: answer.domain must be [lo, hi]']);
    },
    grade: ({ answer }, r) => {
      const { correct } = equivalent(answer.expr, String(r?.text ?? ''), answer);
      return { correct, score: correct ? 1 : 0 };
    },
  },

  /* Put steps in order: the stages of money laundering, the steps of a proof, a
     sentence's words. The answer lists items in the right order; devices shuffle. */
  order: {
    id: 'order', label: 'Put in order', gradedBy: 'server',
    validate: ({ answer }) => errs([!isObj(answer) || !Array.isArray(answer.items) || answer.items.length < 2, 'order: answer.items needs 2 or more entries']),
    grade: ({ answer }, r) => {
      const got = Array.isArray(r?.order) ? r.order : [];
      const n = answer.items.length;
      const inPlace = got.filter((v, i) => v === i).length;
      const correct = got.length === n && inPlace === n;
      return { correct, score: n ? inPlace / n : 0 };
    },
  },

  /* Pair left with right: term and definition, character and sound. */
  match: {
    id: 'match', label: 'Match pairs', gradedBy: 'server',
    validate: ({ answer }) => errs([!isObj(answer) || !Array.isArray(answer.pairs) || answer.pairs.length < 2 || !answer.pairs.every((p) => Array.isArray(p) && p.length === 2), 'match: answer.pairs must be 2+ [left, right] pairs']),
    grade: ({ answer }, r) => {
      const got = new Map((Array.isArray(r?.pairs) ? r.pairs : []).map(([l, rr]) => [l, rr]));
      const n = answer.pairs.length;
      const right = answer.pairs.filter((_, i) => got.get(i) === i).length;
      return { correct: right === n, score: right / n };
    },
  },

  /* Fill the blanks in a passage. `text` marks blanks as {{}}; `blanks` holds the
     accepted answers for each, in order. */
  cloze: {
    id: 'cloze', label: 'Fill in the blanks', gradedBy: 'server',
    validate: ({ answer }) => {
      if (!isObj(answer) || !isStr(answer.text) || !Array.isArray(answer.blanks)) return ['cloze: answer.text and answer.blanks are required'];
      const holes = (answer.text.match(/\{\{\}\}/g) || []).length;
      return errs(
        [holes === 0, 'cloze: answer.text has no {{}} blanks'],
        [holes !== answer.blanks.length, `cloze: ${holes} blanks in text but ${answer.blanks.length} answer lists`],
        [!answer.blanks.every((b) => Array.isArray(b) && b.length && b.every(isStr)), 'cloze: each blank needs a list of accepted strings'],
      );
    },
    grade: ({ answer }, r) => {
      const got = Array.isArray(r?.blanks) ? r.blanks : [];
      const right = answer.blanks.filter((acc, i) => acc.some((a) => normalize(a, answer) === normalize(got[i], answer))).length;
      const n = answer.blanks.length;
      return { correct: right === n, score: right / n };
    },
  },

  /* A plain flashcard: see the front, think, flip, say how it went. The learner is
     the grader, so the review carries the grade itself. */
  flash: {
    id: 'flash', label: 'Flashcard', gradedBy: 'device',
    validate: ({ answer }) => errs([!isObj(answer) || !(isStr(answer.back) || Array.isArray(answer.media)), 'flash: answer.back (or media) is required']),
    grade: () => null,
  },

  /* Device-graded: only the device has the strokes or the audio. */
  ink: deviceKind('ink', 'Draw it', 'the text to write, e.g. a character'),
  speech: deviceKind('speech', 'Say it', 'the text to say'),
  tone: deviceKind('tone', 'Match the pitch', 'the syllable with its tone, e.g. "ma3"'),
};

function getKind(id) { return Object.prototype.hasOwnProperty.call(KINDS, id) ? KINDS[id] : null; }

function validateExercise(ex) {
  const k = getKind(ex.kind);
  if (!k) return [`unknown exercise kind '${ex.kind}' (known: ${Object.keys(KINDS).join(', ')})`];
  if (ex.prompt != null && !isObj(ex.prompt)) return [`${ex.kind}: prompt must be an object`];
  return k.validate({ prompt: ex.prompt || {}, answer: ex.answer });
}

/** Grade on the server where the kind allows; otherwise trust the device's score or
 *  grade. Returns { correct, score } or null when there is nothing to grade with. */
function gradeResponse(ex, response) {
  const k = getKind(ex.kind);
  if (!k) return null;
  if (k.gradedBy === 'server' && response != null) return k.grade({ prompt: ex.prompt || {}, answer: ex.answer }, response);
  return null;
}

module.exports = { KINDS, KIND_IDS: Object.keys(KINDS), getKind, validateExercise, gradeResponse, normalize };
