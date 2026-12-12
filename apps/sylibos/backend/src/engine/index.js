'use strict';
// The SylibOS engine: scheduling (fsrs), mastery (per facet) and lesson building.
// Subject-free by construction: nothing here knows what a word, a formula or a
// regulation is. See ../kinds for how answers are checked.
module.exports = {
  fsrs: require('./fsrs'),
  mastery: require('./mastery'),
  session: require('./session'),
};
