'use strict';
// signals/vocabulary.js — the words of the signal ledger, as pure data (discovery.js reads it).

/** finish/skip: how a song ended · shown/picked: a page of suggestions, and one taken · search ·
 *  stall/slow/error/crash: what went wrong. */
const KINDS = ['finish', 'skip', 'shown', 'picked', 'search', 'stall', 'slow', 'error', 'crash'];
/** Events in one request. */
const MAX_BATCH = 50;

module.exports = { KINDS, MAX_BATCH };
