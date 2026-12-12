'use strict';
// session.js — pick what to practise next.
//
// One lesson, in this order:
//   1. what is due (reviews and relearning), the most forgotten first
//   2. what is mid-learning, so a half-learned facet finishes before a new one starts
//   3. new facets, in course order, once their prerequisites have graduated
// and for each, ONE exercise the device can actually show. The device says which
// exercise kinds it renders (a watch: multiple choice, handwriting, speech, tone; a
// browser: typing and numbers too), so the same course serves both and a facet with
// no exercise the device can show is skipped rather than shown wrong.
//
// Pure: everything it needs comes in as plain data. The server feeds it rows; the watch
// feeds it its offline copy. Both must pick the same lesson from the same data, which
// native/sylibos-engine-cases.json checks.

const F = require('./fsrs');
const M = require('./mastery');

/**
 * @param {object}   input
 * @param {number}   input.now          epoch ms
 * @param {object[]} input.facets       [{ id, itemId, order, requires: [facetId],
 *                                         exercises: [{ id, kind }], state }]
 *                                      `order` is the course position, a number
 * @param {object}   input.itemRequires { itemId: [itemId] }  item prerequisites
 * @param {string[]} [input.kinds]      kinds the device renders; absent means all
 * @param {number}   [input.size]       cards in the lesson (default 10)
 * @param {number}   [input.newLimit]   new facets allowed (default 5)
 * @returns {{ cards: {facetId, exerciseId, kind, reason}[], counts: object }}
 */
function buildSession({ now, facets, itemRequires = {}, kinds, size = 10, newLimit = 5 }) {
  const kindSet = Array.isArray(kinds) && kinds.length ? new Set(kinds) : null;
  const byId = new Map(facets.map((f) => [f.id, f]));
  const byItem = new Map();
  for (const f of facets) {
    if (!byItem.has(f.itemId)) byItem.set(f.itemId, []);
    byItem.get(f.itemId).push(f);
  }
  const shown = (f) => f.exercises.filter((e) => !kindSet || kindSet.has(e.kind));
  const itemGraduated = (itemId) => (byItem.get(itemId) || []).some((f) => M.graduated(f.state));
  const unlocked = (f) =>
    (itemRequires[f.itemId] || []).every(itemGraduated) &&
    (f.requires || []).every((id) => byId.has(id) && M.graduated(byId.get(id).state));

  const due = [];
  const learning = [];
  const fresh = [];
  for (const f of facets) {
    if (!shown(f).length) continue;
    const st = f.state || M.newState();
    if (st.state === 'review' || st.state === 'relearning') {
      if (st.dueAt != null && st.dueAt <= now) due.push(f);
    } else if (st.state === 'learning') {
      learning.push(f);
    } else if (unlocked(f)) {
      fresh.push(f);
    }
  }

  const r = (f) => F.retrievability((now - f.state.lastReviewAt) / F.DAY_MS, f.state.stability);
  due.sort((a, b) =>
    (b.state.state === 'relearning') - (a.state.state === 'relearning') ||
    r(a) - r(b) || a.state.dueAt - b.state.dueAt || cmp(a.id, b.id));
  learning.sort((a, b) => a.state.dueAt - b.state.dueAt || a.order - b.order || cmp(a.id, b.id));
  fresh.sort((a, b) => a.order - b.order || cmp(a.id, b.id));

  const cards = [];
  const take = (list, reason, max) => {
    for (const f of list) {
      if (cards.length >= size || max <= 0) return;
      cards.push({ facetId: f.id, ...pickExercise(f, shown(f)), reason });
      max -= 1;
    }
  };
  take(due, 'due', size);
  take(learning, 'learning', size);
  take(fresh, 'new', newLimit);

  return {
    cards,
    counts: { due: due.length, learning: learning.length, available: fresh.length },
  };
}

/** Which variant to show. Learning wants one not yet answered right (the two-variant
 *  rule); review rotates by repetition count so a known fact is met in new forms. */
function pickExercise(f, candidates) {
  const st = f.state || M.newState();
  let ex;
  if (st.state === 'learning') {
    ex = candidates.find((e) => !st.variantsOk.includes(e.id)) || candidates[0];
  } else if (st.state === 'review' || st.state === 'relearning') {
    ex = candidates[st.reps % candidates.length];
  } else {
    ex = candidates[0];
  }
  return { exerciseId: ex.id, kind: ex.kind };
}

const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);

module.exports = { buildSession, pickExercise };
