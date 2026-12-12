'use strict';
// discovery.js — SylibOS's Weave declarations: what can be DONE to it (CAPABILITIES)
// and READ from it (DATASETS).
//
// SylibOS is a general learning engine. A subject is data (a pack), so nothing here
// names a language, a field or a kind of question: Mandarin, AML compliance and
// calculus are three packs on the same routes. See src/packs.js for the pack format
// and src/kinds for the exercise types.
//
// Pure data, no side effects: the suite-prober, a GUI or an AI composer may require()
// this with no env, database or network. Every route server.js mounts under /api is
// declared here, and a native client (Tonearm) calls only declared routes.
const { resourceKey } = require('@jkos/suite-manifest');
const { idempotencyBodyField } = require('@jkos/weave/activity'); // lean subpath: this file is read as DATA by the prober
const { KIND_IDS } = require('./src/kinds');

const KEY = (k) => resourceKey('sylibos', k); // 'sylibos.courses', … (the invalidation bus key)
const SCOPES = ['sylibos:write'];

const COURSE_ROW = [
  { name: 'id',          type: 'string' },
  { name: 'subject',     type: 'string', label: 'Subject id' },
  { name: 'subject_title', type: 'string' },
  { name: 'title',       type: 'string' },
  { name: 'description', type: 'text' },
  { name: 'version',     type: 'number', label: 'Content version' },
  { name: 'digest',      type: 'string', label: 'Content hash (changes when the pack does)' },
  { name: 'facets',      type: 'number', label: 'Things to learn' },
  { name: 'enrolled',    type: 'boolean' },
  { name: 'progress',    type: 'json', label: 'Counts by level: new, learning, review, mastered; and due' },
];

const STATE_ROW = [
  { name: 'facet',        type: 'string' },
  { name: 'state',        type: 'enum', enum: ['new', 'learning', 'review', 'relearning'] },
  { name: 'level',        type: 'enum', enum: ['new', 'learning', 'review', 'mastered'] },
  { name: 'variantsOk',   type: 'json', label: 'Exercise variants answered right while learning' },
  { name: 'streak',       type: 'number' },
  { name: 'stability',    type: 'number', label: 'FSRS stability, days' },
  { name: 'difficulty',   type: 'number', label: 'FSRS difficulty, 1 to 10' },
  { name: 'reps',         type: 'number' },
  { name: 'lapses',       type: 'number' },
  { name: 'lastReviewAt', type: 'number', label: 'Epoch ms' },
  { name: 'dueAt',        type: 'number', label: 'Epoch ms' },
  { name: 'updatedAt',    type: 'number', label: 'Epoch ms (sync cursor)' },
];

const SETTINGS_ROW = [
  { name: 'newPerDay',  type: 'number', label: 'New things per day' },
  { name: 'lessonSize', type: 'number', label: 'Cards per lesson' },
  { name: 'timeZone',   type: 'string', label: 'IANA time zone (for "today")' },
  { name: 'nudges',     type: 'json',   label: 'Lesson reminders: enabled, perDay, minGapMinutes, windows' },
];

const CAPABILITIES = {
  app: 'sylibos',
  version: 1,
  capabilities: [
    {
      id: 'enroll', label: 'Start a course', method: 'POST', path: '/enrollments',
      body: [{ name: 'course', type: 'string', label: 'Course id', required: true, max: 160, ref: KEY('courses') }],
      returns: [
        { name: 'course_id',   type: 'string' },
        { name: 'enrolled_at', type: 'number', label: 'Epoch ms' },
      ],
      invalidates: [KEY('courses')], scopes: SCOPES,
    },
    {
      id: 'unenroll', label: 'Leave a course', method: 'DELETE', path: '/enrollments/:course',
      body: [{ name: 'course', type: 'string', label: 'Course id', required: true }],
      returns: [{ name: 'removed', type: 'boolean' }],
      doc: 'Stops offering the course. What you learned stays: the answers and their '
        + 'schedule are kept, and enrolling again resumes them.',
      invalidates: [KEY('courses')], scopes: SCOPES,
    },
    {
      id: 'recordReviews', label: 'Record answers', method: 'POST', path: '/reviews',
      body: [
        { name: 'reviews', type: 'json', required: true, label: 'Up to 500 answers: { id (device UUID), facet, exercise?, '
          + 'device?, at (epoch ms or ISO), grade? 1-4, correct?, score? 0-1, response?, ms? }', schema: KEY('reviews') },
        idempotencyBodyField(),
      ],
      returns: [
        { name: 'results', type: 'json', label: 'Per answer: id, facet, duplicate, grade, correct, score' },
        { name: 'states',  type: 'json', label: 'The new state of each facet touched', schema: KEY('state') },
      ],
      doc: 'Idempotent per answer id: a device resending after a dropped upload changes '
        + 'nothing. For kinds the server can check (multiple choice, typed, number, '
        + 'formula, order, match, blanks) send `response` and the server grades it; for '
        + 'kinds only a device can check (handwriting, speech, pitch, flashcard) send the '
        + 'device\'s `score` or `grade`.',
      invalidates: [KEY('state'), KEY('courses'), KEY('reviews')], scopes: SCOPES,
    },
    {
      id: 'updateSettings', label: 'Change learning settings', method: 'PATCH', path: '/settings',
      body: [
        { name: 'newPerDay',  type: 'number', label: 'New things per day (0-200)' },
        { name: 'lessonSize', type: 'number', label: 'Cards per lesson (1-50)' },
        { name: 'timeZone',   type: 'string', label: 'IANA time zone', max: 64 },
        { name: 'nudges',     type: 'json',   label: 'enabled, perDay (0-12), minGapMinutes (15-720), windows [{start,end}]', schema: KEY('settings') },
      ],
      returns: SETTINGS_ROW,
      invalidates: [KEY('settings')], scopes: SCOPES,
    },
    {
      id: 'registerDevice', label: 'Register a device', method: 'POST', path: '/devices',
      body: [
        { name: 'id',    type: 'string', label: 'Stable device id', required: true, max: 100 },
        { name: 'name',  type: 'string', label: 'Name, e.g. "Galaxy Watch 9"', max: 100 },
        { name: 'kinds', type: 'json',   label: `Exercise kinds it can show: ${KIND_IDS.join(', ')}` },
      ],
      returns: [
        { name: 'id',       type: 'string' },
        { name: 'name',     type: 'string' },
        { name: 'kinds',    type: 'json' },
        { name: 'lastSeen', type: 'number' },
      ],
      invalidates: [KEY('devices')], scopes: SCOPES,
    },
    {
      id: 'importPack', label: 'Import a course pack (admin)', method: 'POST', path: '/packs',
      body: [{ name: 'pack', type: 'json', required: true, label: 'A sylibos.pack/1 document (media by sha256 must already be stored)' }],
      returns: [
        { name: 'course',  type: 'string' },
        { name: 'version', type: 'number' },
        { name: 'counts',  type: 'json', label: 'nodes, items, facets, exercises, media, retired' },
      ],
      doc: 'Admins only. Packs with new media files go through scripts/import-pack.js on '
        + 'the server instead, since media travel as files.',
      invalidates: [KEY('courses')], scopes: SCOPES,
    },
  ],
};

const DATASETS = {
  app: 'sylibos',
  version: 1,
  datasets: [
    {
      id: 'courses', label: 'Courses', path: '/courses', cardinality: 'many',
      filters: [], item: COURSE_ROW,
      doc: 'Every course on the server, any subject, with your progress where enrolled.',
    },
    {
      id: 'course', label: 'One course', path: '/courses/:id', cardinality: 'one',
      filters: [], item: [...COURSE_ROW, { name: 'nodes', type: 'json', label: 'Units in order: id, title, description' }],
    },
    {
      id: 'pack', label: 'A course for offline use', path: '/courses/:id/pack', cardinality: 'one',
      filters: [],
      doc: 'The whole course in pack form (sylibos.pack/1), plus `digest`. Sent with an '
        + 'ETag of the digest, so a client asks If-None-Match and gets 304 until the '
        + 'content changes. This is what Tonearm hands to the watch.',
    },
    {
      id: 'state', label: 'What you know in a course', path: '/courses/:id/state', cardinality: 'many',
      filters: [{ name: 'since', type: 'number', label: 'Only rows changed after this epoch ms' }],
      item: STATE_ROW,
    },
    {
      id: 'lesson', label: 'Your next lesson', path: '/courses/:id/lesson', cardinality: 'one',
      filters: [
        { name: 'kinds', type: 'string', label: 'Comma-separated exercise kinds the device can show' },
        { name: 'size',  type: 'number', label: 'Cards (default from settings)' },
        { name: 'new',   type: 'number', label: 'Cap on new facets (never above what is left for today)' },
      ],
      item: [
        { name: 'course', type: 'string' },
        { name: 'counts', type: 'json', label: 'due, learning, available, newToday, newPerDay' },
        { name: 'cards',  type: 'json', label: 'facet, exercise, kind, reason, item, prompt, and answer or choices' },
      ],
    },
    {
      id: 'reviews', label: 'Your answers', path: '/reviews', cardinality: 'many',
      filters: [
        { name: 'since', type: 'number', label: 'Answered after this epoch ms' },
        { name: 'limit', type: 'number', label: 'At most this many (default 100, max 1000)' },
      ],
      item: [
        { name: 'id', type: 'string' }, { name: 'facet', type: 'string' }, { name: 'exercise', type: 'string' },
        { name: 'device', type: 'string' }, { name: 'grade', type: 'number' }, { name: 'correct', type: 'boolean' },
        { name: 'score', type: 'number' }, { name: 'ms', type: 'number' }, { name: 'at', type: 'number' },
      ],
    },
    { id: 'settings', label: 'Learning settings', path: '/settings', cardinality: 'one', filters: [], item: SETTINGS_ROW },
    {
      id: 'devices', label: 'Your devices', path: '/devices', cardinality: 'many', filters: [],
      item: [{ name: 'id', type: 'string' }, { name: 'name', type: 'string' }, { name: 'kinds', type: 'json' }, { name: 'lastSeen', type: 'number' }],
    },
    {
      id: 'kinds', label: 'Exercise kinds', path: '/kinds', cardinality: 'many', filters: [],
      item: [{ name: 'id', type: 'string' }, { name: 'label', type: 'string' }, { name: 'gradedBy', type: 'enum', enum: ['server', 'device'] }],
    },
    {
      id: 'media', label: 'A media file by hash', path: '/media/:sha256', cardinality: 'one', filters: [],
      doc: 'Audio or images a course uses, by sha256. Immutable, so cached forever.',
    },
  ],
};

module.exports = { CAPABILITIES, DATASETS };
