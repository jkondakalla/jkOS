'use strict';
// discovery.js — BeigeBoard's Weave discovery declarations, as importable DATA.
//
// What can be DONE to BeigeBoard (CAPABILITIES, the write contract) and what can be
// READ from it (DATASETS, the read contract), declared once as pure data so the
// server can serve them AND any tool — the suite-prober, a workshop GUI, an AI
// composer — can `require()` and lint them without parsing server.js. (Previously
// these were inline `const`s in the server, invisible to everything but the running
// process — the "sources of truth must be importable data" rule.)
//
// Zero side effects on purpose (and its one dep, @jkos/suite-manifest, is itself
// zero-dep pure data): this file is required both by the live backend and by offline
// tooling, so it must be safe to load in a checkout with no env, no DB, no network.
// The canonical TS shapes are @jkos/weave/src/{capability,dataset}.ts; the structural
// rule is @jkos/weave/src/shared/docShape.js (serveCapabilities/serveDatasets validate
// at boot).
//
// The invalidation bus key is DERIVED from the app id via resourceKey (ToDo A5), not a
// free-typed 'beigeboard.items' repeated on each capability + the dataset.
/** cadence_days as a person says it. */
const WEEKDAYS = { monday: '0', tuesday: '1', wednesday: '2', thursday: '3', friday: '4', saturday: '5', sunday: '6', weekdays: '0,1,2,3,4', weekend: '5,6', daily: '0,1,2,3,4,5,6' };

const { resourceKey } = require('@jkos/suite-manifest');
const { defineActivity, canonicalTime, extRef, checkExtRefDoc, extRefFieldDoc, idempotencyBodyField } = require('@jkos/weave/activity'); // D6/D7 (lean subpath — this file is imported as DATA by the prober)
// ITEM_SHAPE is DERIVED (ARCH-1) from the one per-column list in src/item-fields —
// the same source src/schema.js derives ITEM_COLUMNS + the import cleaner tables
// from. So the row a peer READS (this shape), the columns the server WRITES
// (ITEM_COLUMNS), and the caps/enums it ENFORCES are provably one schema, not four
// hand-synced copies (the drift class behind BUG-1/3/7). item-fields.js is pure,
// zero-dep data, so requiring it keeps this file offline-safe for the prober.
const { ITEM_SHAPE } = require('./src/item-fields');

/* ── D7 / BB-5: the EXT_REF SCHEMES this app writes ───────────────────────────────
   ⚠️ One `ext_ref` column held four incompatible schemes and NOTHING said so —
   `beigeboard:41` (a suite app's row), `itunes:1234567` (an external catalog, from
   KourOS's audiobook metadata), and the two below. The audit found three of the four. The finding is
   stated from the reader's side, which is the right side: an AI author reading the
   dataset docs could not tell them apart, because the column's meaning lived in four
   source files and no document.

   Declared here, in the app that WRITES them, and projected into the `ext_ref`
   field's `doc` string below so the prose a reader sees is GENERATED from this and
   cannot drift from it. `pnpm check:refs` proves the suite's schemes are globally
   disjoint and that no source literal writes an undeclared prefix. See
   packages/weave/src/shared/extref.js for the three classes and for why this is an
   ALLOCATION rather than a reformat of the stored data. */
const EXT_REFS = {
  app: 'beigeboard',
  version: 1,
  schemes: [
    {
      id: 'routine', class: 'internal', label: "One occurrence the routine engine minted",
      shape: 'routine:<routineId>:<YYYY-MM-DD>  |  routine:<routineId>:<weekStart>#<n>',
    },
    {
      id: 'routinedoc', class: 'internal', label: 'A routine document, keyed by slug (the import round-trip key)',
      shape: 'routinedoc:<slug>',
    },
  ],
};
const extRefsErr = checkExtRefDoc(EXT_REFS);
if (extRefsErr) throw new Error(`beigeboard ext_ref schemes: ${extRefsErr}`);

// The library's collection vocabulary comes from the routine spec (ARCH-1 again):
// the same closed list the validator enforces and the editor's dropdown renders, so
// a peer cannot be told a collection exists that a write would then reject.
// routine-spec.js is zero-dep, pure, side-effect-free data + functions, so requiring
// it keeps this file offline-safe for the prober exactly as item-fields.js does.
const { COLLECTIONS: LIBRARY_COLLECTIONS, UNITS: LIBRARY_UNITS, LOAD_UNITS: LIBRARY_LOAD_UNITS } = require('@jkos/routine-spec');

/** This app's polled resources. Writers bump them; the datasets read them. */
const ITEMS_KEY = resourceKey('beigeboard', 'items');     // 'beigeboard.items'
/* The library is its OWN key, not part of `items`. Editing an exercise must not
   invalidate every task in every peer's cache, and adding a task must not make a
   library browser refetch — they change on completely different rhythms. */
const LIBRARY_KEY = resourceKey('beigeboard', 'library'); // 'beigeboard.library'

/* The shape of ONE items row. createItem/completeItem RESOLVE TO this, and the
   `items` dataset reads it — declared once (in item-fields) so a capability's
   OUTPUT stud and the dataset's row are provably the same `beigeboard.items`
   shape (no drift). It declares EVERY column a `SELECT *` row through toRow
   returns, and every `kind` the API emits (goal/milestone/routine included).

   A ROUTINE is a pattern row, never a scheduled one — a peer that just wants
   work to do should read `kind=task` and ignore routines entirely: their
   occurrences ARE tasks (minted under them by src/routines.js) and carry an
   `ext_ref` of `routine:<id>:<date>`, so `?ext_ref_prefix=routine:` lists them. */

/* ONE library row: what the `library` dataset reads, and what saving or editing an entry
   returns, declared once so the two are provably the same shape. */
const LIBRARY_ENTRY = [
    { name: 'id',         type: 'number' },
    { name: 'user_id',    type: 'number' },
    { name: 'collection', type: 'enum',   enum: LIBRARY_COLLECTIONS },
    { name: 'slug',       type: 'string', label: 'What a step\'s `ref` names' },
    { name: 'title',      type: 'string' },
    { name: 'notes',      type: 'string' },
    { name: 'unit',       type: 'string' },
    { name: 'load_unit',  type: 'string' },
    { name: 'tags',       type: 'json',   of: 'string' },
    /* Their shape is the routine document's (a step's variants and defaults), which
       the vocabulary declares — not this dataset, which is what they used to point at. */
    { name: 'variants',   type: 'json',   label: 'The difficulty ladder, easiest → hardest', schema: 'beigeboard.routineVocabulary' },
    { name: 'defaults',   type: 'json',   label: 'Step defaults: sets, target, load, rest, progression', schema: 'beigeboard.routineVocabulary' },
    { name: 'source',     type: 'string', label: 'Where the entry came from (the starter set, or you)' },
    { name: 'created_at', type: 'string' },
    { name: 'updated_at', type: 'string' },
];

/* ── What can be DONE to BeigeBoard (the write contract) ─────────────────────── */
const CAPABILITIES = {
  app: 'beigeboard',
  version: 1,
  capabilities: [
    {
      id: 'createItem', label: 'Add a task', method: 'POST', path: '/items',
      // ai: false — a field no sentence to the assistant is about, which it otherwise fills in.
      body: [
        { name: 'title',          type: 'string', label: 'Title', required: true, max: 500 },
        { name: 'week_start',     type: 'date',   label: 'Week bench (ISO Monday)', ai: false },
        { name: 'due_date',       type: 'date',   label: 'Due date' },
        { name: 'scheduled_time', type: 'time',   label: 'Time' },
        { name: 'notes',          type: 'text',   label: 'Notes' },
        { name: 'kind',           type: 'enum',   label: 'Kind', enum: ['task', 'event', 'goal', 'milestone', 'routine'], default: 'task' },
        // The tree (decomposition): a goal holds milestones, a milestone holds tasks. The
        // server has always taken these three, and the web's goal and list adds send them; a
        // write the declaration didn't name was one a peer couldn't know it could make.
        // parent_id must be one of the caller's own items (validParentId), or it is a 400.
        { name: 'parent_id',      type: 'number', label: 'Under (a goal or milestone of yours)', ref: 'beigeboard.items', ai: false },
        { name: 'scope',          type: 'string', label: "Scope: 'day', 'week', 'month', 'year' or 'project'", max: 20, ai: false },
        { name: 'accent',         type: 'string', label: 'Accent (a colour)', max: 40, ai: false },
        { name: 'tags',           type: 'string', label: 'Tags (comma-separated)', ai: false },
        { name: 'ext_ref',        type: 'string', label: 'External ref', ai: false },
        // Routine cadence. Declared on the WRITE contract because a peer creating a
        // kind:'routine' with no cadence would create an inert row — the two fields
        // are the routine. The occurrences it produces are plain tasks a peer reads
        // through the `items` dataset like any other, with no routine concept
        // needed; see src/routines.js.
        { name: 'cadence_days',   type: 'string', label: 'Repeats every week on these days (offsets from Monday, "0,2,4")', words: WEEKDAYS, implies: { kind: 'routine' } },
        { name: 'cadence_count',  type: 'number', label: 'Routine: times per week', ai: false },
        // The routine DOCUMENT — steps and progression rules (src/routine-spec.js).
        // Declared here for the same reason the cadence is: a peer creating a
        // routine without it creates a session with no content. Prefer
        // `importRoutine` below for anything more than a one-line document — it
        // resolves library refs, is idempotent by slug, and returns the lint.
        { name: 'spec',           type: 'json',   label: 'Routine: the step document', schema: 'beigeboard.routineVocabulary', ai: false },
        // WEAVE.md §3.4 — a repeated key replays the first create instead of adding a
        // second row. Declared, because the declaration IS the protection: a caller
        // reading this doc cannot otherwise know the door dedups.
        idempotencyBodyField(),
      ],
      returns: ITEM_SHAPE,
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
    },
    /* ── Dependencies (D12) ───────────────────────────────────────────────────
       ⭐ The one relationship this schema could not express. It already had
       DECOMPOSITION (`parent_id` — B is part of A) and ORDERING (`position` — B
       comes after A on a list); it had nothing for BLOCKING — "B cannot start until
       A ships" — which is the question a planner exists to answer. Decomposition is
       a tree; blocking is a DAG, and a row can be blocked by several things in
       different branches at once, so it is an edge table and never could have been
       a column.
       Declared because a peer scheduling work needs to know an item is blocked
       before it offers it as today's next thing — the whole reason the edge is
       worth storing. */
    {
      id: 'addDependency', label: 'Block this until that ships', method: 'POST', path: '/items/:id/deps',
      body: [
        { name: 'id',         type: 'number', label: 'The blocked item', required: true },
        { name: 'depends_on', type: 'number', label: 'The item that must finish first', required: true, ref: 'beigeboard.items' },
      ],
      returns: [
        { name: 'blocked',    type: 'boolean', label: 'Still blocked (any dependency unfinished)' },
        { name: 'blocked_by', type: 'json',    label: 'The items this one waits on', schema: 'beigeboard.items' },
        { name: 'blocks',     type: 'json',    label: 'The items waiting on this one', schema: 'beigeboard.items' },
      ],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
    },
    {
      id: 'removeDependency', label: 'Unblock', method: 'DELETE', path: '/items/:id/deps/:dep',
      body: [
        { name: 'id',  type: 'number', label: 'The blocked item', required: true },
        { name: 'dep', type: 'number', label: 'The dependency to drop', required: true },
      ],
      returns: [
        { name: 'blocked',    type: 'boolean', label: 'Still blocked' },
        { name: 'blocked_by', type: 'json',    label: 'The items this one waits on', schema: 'beigeboard.items' },
        { name: 'blocks',     type: 'json',    label: 'The items waiting on this one', schema: 'beigeboard.items' },
      ],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
    },
    {
      id: 'completeItem', label: 'Mark done', method: 'PATCH', path: '/items/:id',
      body: [
        { name: 'id',        type: 'number',  label: 'Item id', required: true },
        { name: 'completed', type: 'boolean', label: 'Completed', required: true, default: true },
      ],
      returns: ITEM_SHAPE,
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
    },
    {
      // General partial update — the load-bearing capability for cross-app
      // scheduling. Drag reschedule (and Today's carried-reschedule) commit through
      // THIS: any subset of the schedulable fields is patched. completeItem stays a
      // narrow, intent-named alias for the common "mark done" case; this is the
      // open seam everything else (move a date/time, rename, recolour) maps onto.
      // The server's PATCH /items/:id route already accepts any ITEM_COLUMNS field;
      // this widens only the DECLARED contract so peers can discover the write.
      id: 'updateItem', label: 'Reschedule / edit', method: 'PATCH', path: '/items/:id',
      body: [
        { name: 'id',             type: 'number', label: 'Item id', required: true },
        { name: 'week_start',     type: 'date',   label: 'Week bench (ISO Monday)', ai: false },
        { name: 'due_date',       type: 'date',   label: 'Due date' },
        { name: 'end_date',       type: 'date',   label: 'End date (multi-day)' },
        { name: 'scheduled_time', type: 'time',   label: 'Start time' },
        { name: 'scheduled_end',  type: 'time',   label: 'End time' },
        { name: 'title',          type: 'string', label: 'Title', max: 500 },
        { name: 'notes',          type: 'text',   label: 'Notes' },
        { name: 'accent',         type: 'string', label: 'Accent', ai: false },
        { name: 'kind',           type: 'enum',   label: 'Kind', enum: ['task', 'event'], ai: false },
        { name: 'cadence_days',   type: 'string', label: 'Routine: days (offsets from Monday, "0,2,4")', ai: false },
        { name: 'cadence_count',  type: 'number', label: 'Routine: times per week', ai: false },
        { name: 'spec',           type: 'json',   label: 'Routine: the step document', schema: 'beigeboard.routineVocabulary', ai: false },
        { name: 'cadence_rule',   type: 'string', label: "Routine: cadence beyond weekly ('every_n_days:3', 'monthly:15', 'rolling:3', 'rrule:…')", ai: false },
        // On an OCCURRENCE, not on the routine: what the user actually did. It is
        // the one field the progression engine reads BACK — an `autoregulated`
        // step advances only when the log says the top of its range was met — so a
        // peer that records real sets is feeding the routine, not just annotating
        // it. Shape: { steps: { <stepKey>: { done, met, sets: [{value, load}] } } }.
        { name: 'performed',      type: 'json',   label: 'Occurrence: what was actually done' , schema: 'beigeboard.routineVocabulary', ai: false },
        { name: 'deload_override', type: 'number', label: 'Occurrence: 1 = take this one easy (prefer POST /items/:id/deload, which also reconciles)', ai: false },
      ],
      returns: ITEM_SHAPE,
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Patches any subset of an item\'s schedulable fields. Drag reschedule maps to this. Pass id + only the fields to change.',
    },
    {
      /* One document → one routine, created or updated. The AI-facing door, and
         the reason it exists rather than leaving callers to POST /items with a
         `spec`: it resolves library `ref`s into complete steps, it is IDEMPOTENT by
         slug (a retry after a timeout updates rather than duplicating), it accepts
         `days: ['mon','thu']` as well as the raw Monday-offset encoding, and it
         returns the LINT — the tier that says "no step in this routine ever gets
         harder", which is the way an AI-authored routine actually fails. */
      id: 'importRoutine', ai: false, label: 'Import a routine (JSON document)', method: 'POST', path: '/routines/import',
      body: [
        { name: 'slug',          type: 'string', label: 'Stable id — re-importing the same slug UPDATES' },
        { name: 'title',         type: 'string', label: 'Title', required: true, max: 500 },
        { name: 'days',          type: 'json',   label: 'Days — ["mon","thu"] or [0,3]', schema: 'beigeboard.routineVocabulary' },
        { name: 'cadence_count', type: 'number', label: 'Times per week (surplus over `days` floats to the week bench)' },
        { name: 'time',          type: 'time',   label: 'Time of day' },
        { name: 'spec',          type: 'json',   label: 'The step document — steps, progression, phases, vars', required: true , schema: 'beigeboard.routineVocabulary' },
        // The rest of what a routine's own document carries (GET /routines/:id's `document`),
        // so re-importing it, the way a routine is changed, is a declared write. The import
        // has always read them (routes/routines.js prepareRoutine).
        { name: 'notes',         type: 'text',   label: 'Notes (kept to 5000 characters)' },
        { name: 'cadence_days',  type: 'string', label: 'Days as Monday offsets ("0,3"); `days` is read first' },
        { name: 'cadence',       type: 'string', label: "Cadence beyond weekly ('every_n_days:3', 'monthly:15', 'rolling:3', 'rrule:…')" },
        { name: 'end_time',      type: 'time',   label: 'End time' },
        { name: 'accent',        type: 'string', label: 'Accent' },
        { name: 'status',        type: 'enum',   label: 'Status (anything else is active)', enum: ['active', 'parked', 'done'] },
        { name: 'revision_note', type: 'string', label: 'Why this version: kept beside it in the revision history (routineRevisions)' },
      ],
      returns: [
        { name: 'ok',       type: 'boolean' },
        { name: 'slug',     type: 'string' },
        { name: 'created',  type: 'boolean' },
        { name: 'routine',  type: 'json', label: 'The created/updated routine row' , schema: 'beigeboard.routineVocabulary' },
        { name: 'summary',  type: 'string', label: 'The document in one line' },
        { name: 'warnings', type: 'json', label: 'Lint — accepted, but probably not what you meant', schema: 'beigeboard.routineVocabulary' },
        { name: 'minted',   type: 'number', label: 'Occurrences minted across the horizon' },
      ],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Creates or updates one routine from a JSON document. Idempotent by slug. ?dryRun=1 validates and renders the first four sessions without writing. GET /api/routines/vocabulary returns every legal value plus a worked example — read it first.',
    },
    {
      /* Reusable sub-tasks: exercises, recipes, pieces, chores. A routine step
         references one with `ref: '<slug>'` and inherits its unit, rest interval,
         variant ladder and default progression — which is what lets an author who
         knows nothing about programming a lift still produce a sane one. */
      id: 'importLibrary', label: 'Import library entries', method: 'POST', path: '/library/import',
      body: [{ name: 'entries', type: 'json', label: 'Array of { collection, slug, title, unit, variants, defaults }', required: true, schema: 'beigeboard.library' }],
      returns: [
        { name: 'ok',      type: 'boolean' },
        { name: 'created', type: 'number' },
        { name: 'updated', type: 'number' },
        { name: 'failed',  type: 'json', label: 'Entries rejected, with the reason', schema: 'beigeboard.library' },
      ],
      invalidates: [LIBRARY_KEY], scopes: ['beigeboard:write'],
      doc: 'Bulk upsert by (collection, slug) — safe to resend. Teaches the app a whole domain in one call. GET /api/library/export returns the same document back.',
    },
    /* One entry at a time: the library browser's add, edit and delete. Mounted all along
       (routes/routines.js) and declared 2026-11-17, when a second client (the native app,
       TODO §10 H4) needed them: only the bulk import had been. The write CLEANS rather than
       refuses (src/library.js cleanEntry): text is trimmed to its limit and an unknown
       collection or unit is filed as custom or none, so no field here declares a `max`. */
    {
      id: 'saveLibraryEntry', label: 'Add a library entry (or replace one)', method: 'POST', path: '/library',
      body: [
        { name: 'slug',       type: 'string', label: "What a step's ref names: with the collection, the key a save replaces (made from the title when absent)" },
        { name: 'collection', type: 'enum',   label: 'Collection (anything else is filed as custom)', enum: LIBRARY_COLLECTIONS },
        { name: 'title',      type: 'string', label: 'Title (kept to 200 characters)' },
        { name: 'notes',      type: 'text',   label: 'Notes (kept to 2000 characters)' },
        { name: 'unit',       type: 'enum',   label: 'What a set counts (anything else is none)', enum: LIBRARY_UNITS },
        { name: 'load_unit',  type: 'enum',   label: 'What a load is measured in (anything else is none)', enum: LIBRARY_LOAD_UNITS },
        { name: 'tags',       type: 'json',   label: 'Tags: up to 12, of 40 characters each', of: 'string' },
        { name: 'variants',   type: 'json',   label: 'The difficulty ladder, easiest → hardest (up to 12)', schema: 'beigeboard.routineVocabulary' },
        { name: 'defaults',   type: 'json',   label: 'Step defaults: sets, target, load, rest, progression', schema: 'beigeboard.routineVocabulary' },
      ],
      returns: LIBRARY_ENTRY,
      invalidates: [LIBRARY_KEY], scopes: ['beigeboard:write'],
      doc: 'Upserts by (collection, slug): 201 when it made one, 200 when it replaced one. Needs a slug or a title.',
    },
    {
      id: 'updateLibraryEntry', label: 'Edit a library entry', method: 'PATCH', path: '/library/:id',
      body: [
        { name: 'id',         type: 'number', label: 'Entry id', required: true },
        { name: 'collection', type: 'enum',   label: 'Collection (anything else is filed as custom)', enum: LIBRARY_COLLECTIONS },
        { name: 'title',      type: 'string', label: 'Title (kept to 200 characters)' },
        { name: 'notes',      type: 'text',   label: 'Notes (kept to 2000 characters)' },
        { name: 'unit',       type: 'enum',   label: 'What a set counts (anything else is none)', enum: LIBRARY_UNITS },
        { name: 'load_unit',  type: 'enum',   label: 'What a load is measured in (anything else is none)', enum: LIBRARY_LOAD_UNITS },
        { name: 'tags',       type: 'json',   label: 'Tags: up to 12, of 40 characters each', of: 'string' },
        { name: 'variants',   type: 'json',   label: 'The difficulty ladder, easiest → hardest (up to 12)', schema: 'beigeboard.routineVocabulary' },
        { name: 'defaults',   type: 'json',   label: 'Step defaults: sets, target, load, rest, progression', schema: 'beigeboard.routineVocabulary' },
      ],
      returns: LIBRARY_ENTRY,
      invalidates: [LIBRARY_KEY], scopes: ['beigeboard:write'],
      doc: 'Patches only the fields given. Routines that ref the entry pick the change up on their next render.',
    },
    {
      id: 'deleteLibraryEntry', label: 'Delete a library entry', method: 'DELETE', path: '/library/:id',
      body: [{ name: 'id', type: 'number', label: 'Entry id', required: true }],
      returns: [{ name: 'ok', type: 'boolean' }],
      invalidates: [LIBRARY_KEY], scopes: ['beigeboard:write'],
    },
    {
      /* "Take this one easy." Its own capability rather than a `deload_override`
         PATCH because it must reconcile in the same breath: a deloaded session
         spends NO RUNG on the cycle ladder, so the sessions after it shift back and
         re-render. A peer setting the column alone would leave the ladder wrong. */
      id: 'deloadSession', label: 'Take this session easy', method: 'POST', path: '/items/:id/deload',
      body: [
        { name: 'id',     type: 'number',  label: 'Occurrence id', required: true },
        { name: 'deload', type: 'boolean', label: 'true = lighter (default) · false = force normal', default: true },
        { name: 'clear',  type: 'boolean', label: 'Hand the decision back to the programme' },
      ],
      returns: ITEM_SHAPE,
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Renders one session at the deload factor and gives it no rung on the cycle ladder, so taking it easy costs no progress. Refuses the past — a record is not editable.',
    },
    {
      id: 'deleteItem', label: 'Delete', method: 'DELETE', path: '/items/:id',
      body: [{ name: 'id', type: 'number', label: 'Item id', required: true }],
      returns: [{ name: 'ok', type: 'boolean' }],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
    },
    {
      // Bulk/AI import: one JSON document → a whole goal→milestone→task tree in one
      // transaction. Body is a document, not a flat form, so `items`/`defaults` are
      // declared as JSON; the canonical use is a direct POST (see README → Importing).
      id: 'importItems', label: 'Import (JSON tree)', method: 'POST', path: '/import',
      body: [
        { name: 'items',    type: 'json', label: 'Items — a nested tree or a flat ref/parent list', required: true, schema: 'beigeboard.items' },
        { name: 'defaults', type: 'json', label: 'Field defaults applied to every item (optional)', schema: 'beigeboard.items' },
        // WEAVE.md §3.4 — an AI job's write-back sends one derived from the job id, so a
        // job that finishes twice imports once. Ignored by ?dryRun=1.
        idempotencyBodyField(),
      ],
      returns: [
        { name: 'ok',       type: 'boolean' },
        { name: 'created',  type: 'number' },
        { name: 'items',    type: 'json', label: 'The created items (flattened, with ids)', schema: 'beigeboard.items' },
        { name: 'warnings', type: 'json', label: 'Non-fatal per-item notes', schema: 'beigeboard.items' },
      ],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Creates a nested goal→milestone→task tree (or a flat list linked by ref/parent) in one transaction. Validated before any write; ?dryRun=1 previews. See README → Importing tasks & goals.',
    },
    // NO AI capabilities here. BeigeBoard used to declare `parseTask` + `breakdownGoal`
    // over its own /api/ai/* routes, which proxied a synchronous Ollama chat call. That
    // whole surface is retired: AI belongs to a separate app, it is ASYNCHRONOUS (202 {job_id} →
    // poll), and its results come back INTO BeigeBoard through `createItem`/`importItems`
    // below via delegated write-back. So an AI parse is an AI app's capability composed with
    // a BeigeBoard one — not a second, parallel AI surface bolted onto this app.

    /* ── The routine + calendar writes (BB-7) ─────────────────────────────────
     * Served and undeclared until 2026-08-27. `routines/bundle` in particular is
     * how a whole authored routine arrives, and it was reachable only by reading
     * the source — the exact surface an AI author most needs to find. */
    {
      id: 'importRoutineBundle', ai: false, label: 'Import a routine bundle', method: 'POST', path: '/routines/bundle',
      /* The bundle IS the body (readBundle): its keys at the top level, never wrapped. This
         declared { bundle, dryRun } until 2026-11-17, and a peer that sent that got "nothing
         to import"; dryRun was never a body field but the ?dryRun=1 query the web sends. */
      body: [
        { name: 'kind',     type: 'string', label: "'jkos.beigeboard.bundle'" },
        { name: 'library',  type: 'json',   label: 'Library entries, imported first so a routine here may ref them', schema: 'beigeboard.library' },
        { name: 'routines', type: 'json',   label: 'Routine documents, each as importRoutine takes one', schema: 'beigeboard.routineVocabulary' },
        { name: 'routine',  type: 'json',   label: 'One routine document, the same thing said a shorter way', schema: 'beigeboard.routineVocabulary' },
      ],
      returns: [
        { name: 'routine',  type: 'json',   label: 'The routine as stored' , schema: 'beigeboard.routineVocabulary' },
        { name: 'library',  type: 'json',   label: 'Library entries created or matched' , schema: 'beigeboard.library' },
        { name: 'warnings', type: 'json',   label: 'Lint — accepted, but worth a look', schema: 'beigeboard.routineVocabulary' },
      ],
      invalidates: [ITEMS_KEY, LIBRARY_KEY], scopes: ['beigeboard:write'],
      doc: 'One document carrying a routine AND the library entries its steps reference, so an '
        + 'author submits a complete unit rather than ordering two imports correctly. ?dryRun=1 '
        + 'returns the same report and writes nothing.',
    },
    {
      id: 'syncCalendar', label: 'Pull a connected calendar', method: 'POST', path: '/calendar/:provider/sync',
      body: [{ name: 'provider', type: 'enum', label: 'Provider', enum: ['google', 'outlook', 'icloud'], required: true }],
      /* What syncBody (src/calendar/replace.js) answers. This said imported/updated/removed
         until 2026-11-17, which nothing ever returned: a reader trusting it saw three zeros on
         every sync. calendar.sandbox holds the answer to this list now. */
      returns: [
        { name: 'ok',      type: 'boolean' },
        { name: 'synced',  type: 'number',  label: "This calendar's events now on the board (the window is replaced whole)" },
        { name: 'skipped', type: 'boolean', label: 'Nothing was replaced: the provider answered empty while the board held its events (?force=1 overrides)' },
        { name: 'reason',  type: 'string',  label: "Why it was skipped: 'empty-upstream' (absent when not skipped)" },
      ],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Pull-only: reads the connected calendar and reconciles its events into `items`. '
        + 'Nothing is ever written back to the provider. ⚠️ Declared as one capability over a '
        + '`:provider` path because the three providers are the same operation — the three '
        + 'hand-rolled route copies behind it are what RESET Stage D item 10 folds onto '
        + 'defineConnector.',
    },
    {
      id: 'disconnectCalendar', label: 'Disconnect a calendar', method: 'DELETE', path: '/auth/:provider',
      body: [{ name: 'provider', type: 'enum', label: 'Provider', enum: ['google', 'outlook', 'icloud'], required: true }],
      returns: [{ name: 'ok', type: 'boolean' }],
      invalidates: [ITEMS_KEY], scopes: ['beigeboard:write'],
      doc: 'Drops the stored credential and the events it owned. ⚠️ The current implementation '
        + 'raw-DELETEs those items rather than routing through cascadeDelete — Stage D item 10.',
    },
  ],
};

/* ── What can be READ from BeigeBoard (the read contract) ────────────────────── */
const DATASETS = {
  app: 'beigeboard',
  version: 1,
  datasets: [
    {
      id: 'items', label: 'Tasks & events', path: '/items',
      // Each filter carries its OWN enforcement mapping (column/op): the server's
      // list endpoint derives the SQL filter from these via filterSpec(), so what the
      // dataset DECLARES it can be read by is exactly what it filters on (no drift).
      filters: [
        { name: 'kind',           type: 'enum',   label: 'Kind', enum: ['task', 'event', 'routine'],      column: 'kind',       op: 'eq' },
        { name: 'scope',          type: 'string', label: 'Scope',                                          column: 'scope',      op: 'eq' },
        { name: 'week_start',     type: 'date',   label: 'Week bench (ISO Monday)',                        column: 'week_start', op: 'eq' },
        { name: 'due_date',       type: 'date',   label: 'Due date',                                       column: 'due_date',   op: 'eq' },
        { name: 'completed',      type: 'boolean', label: 'Done',                                          column: 'completed',  op: 'eq' },
        { name: 'ext_ref_prefix', type: 'string', label: 'External-ref prefix (an app\'s own items)',      column: 'ext_ref',    op: 'prefix', doc: extRefFieldDoc(EXT_REFS) },
        { name: 'since',          type: 'string', label: 'Updated since (updated_at delta)',               column: 'updated_at', op: 'gt' },
        { name: 'tags',           type: 'string', label: 'Tags (comma-separated; ANDed)',                  column: 'tags',       op: 'tags' },
      ],
      item: ITEM_SHAPE,
      invalidates: [ITEMS_KEY],
    },
    {
      /* D12 — what blocks this item, and what finishing it unblocks. BOTH
         directions, because both are questions a person actually asks: "why can't I
         start this" and "what does doing this free up" — the second being the
         reason to do it first.
         `blocked` is DERIVED on every read, never stored. A stored flag would have
         to be maintained by every write path that can complete an item, and would
         be wrong the moment one of them forgot. */
      id: 'itemDeps', label: 'What blocks this, and what it blocks', path: '/items/:id/deps',
      cardinality: 'one',
      filters: [],
      item: [
        { name: 'blocked',    type: 'boolean', label: 'Any dependency still unfinished' },
        { name: 'blocked_by', type: 'json',    label: 'Items this one waits on', schema: 'beigeboard.items' },
        { name: 'blocks',     type: 'json',    label: 'Items waiting on this one', schema: 'beigeboard.items' },
      ],
      doc: 'One item\'s dependency edges. An item is `blocked` while any item in '
        + '`blocked_by` is unfinished — decomposition (parent_id) and ordering '
        + '(position) are separate and unrelated relationships.',
      invalidates: [ITEMS_KEY],
    },
    {
      /* The routine document, resolved. `GET /items` already returns the raw `spec`
         column; this returns each routine with its spec NORMALISED — library refs
         resolved into complete steps, defaults filled, the one-line summary
         computed — which is what a consumer actually wants and what it would
         otherwise have to reimplement routine-spec.js to get. */
      id: 'routines', label: 'Routines (with their step documents)', path: '/routines',
      filters: [],
      /* The items row with `spec` REPLACED — parsed and normalised here, a string in
         /items — not declared a second time beside it: a field named twice is a field
         whose type a reader has to guess. `cadence` and `metric` were declared and
         never answered; the metric is its own read (routineMetric). */
      item: [
        ...ITEM_SHAPE.map((f) => (f.name === 'spec'
          ? { name: 'spec', type: 'json', label: 'The normalised step document', schema: 'beigeboard.routineVocabulary' }
          : f)),
        { name: 'summary', type: 'string', label: 'The document in one line' },
      ],
      invalidates: [ITEMS_KEY],
    },
    {
      /* The reusable sub-tasks routines are built out of. Read this BEFORE
         authoring a routine: the `slug`s here are what a step's `ref` names, and
         the entries carry the units, rest intervals and difficulty ladders that
         make a generated routine sane rather than merely valid. */
      id: 'library', label: 'Library (exercises, recipes, drills)', path: '/library',
      filters: [
        // BB-9: both filters carry their own enforcement now, so the SQL derives
        // from the declaration. `q` spans three columns — the reason its WHERE used
        // to be hand-written — which the `search` op now expresses declaratively.
        { name: 'collection', type: 'enum',   label: 'Collection', enum: LIBRARY_COLLECTIONS,
          column: 'collection', op: 'eq' },
        { name: 'q',          type: 'string', label: 'Search title, slug or tags',
          op: 'search', columns: ['title', 'slug', 'tags'] },
      ],
      item: LIBRARY_ENTRY,
      invalidates: [LIBRARY_KEY],
    },

    /* ── The routine reads (BB-7) ──────────────────────────────────────────────
     *
     * ⚠️ BeigeBoard served ~40 routes and declared 8 paths. These six were among
     * the invisible ones: everything about how a routine is PERFORMED — its
     * metric, its history, what the next occurrence would look like, how the
     * document has changed — existed only if you read the source. That is the
     * defect §3 calls the worst class, because it misinforms rather than merely
     * omitting: a reader trusting the declaration concludes the data isn't there.
     *
     * `:id` paths are per-routine reads rather than filtered lists, so their
     * parameters are `computed` — there is no WHERE clause to map them to. */
    {
      /* One routine as the document importRoutine takes back: how a routine is CHANGED
         (read it, edit it, re-import it; the slug makes it an update). Mounted all along,
         declared 2026-11-17 for the native app (TODO §10 H4). */
      id: 'routine', label: 'One routine, with its document', path: '/routines/:id',
      cardinality: 'one',
      filters: [],
      item: [
        ...ITEM_SHAPE,
        { name: 'document', type: 'json', label: 'What importRoutine accepts back: slug, title, days, cadence, time, spec…', schema: 'beigeboard.routineVocabulary' },
        { name: 'warnings', type: 'json', label: 'The lint, as {path, code, message}', schema: 'beigeboard.routineVocabulary' },
      ],
      invalidates: [ITEMS_KEY],
    },
    {
      /* Whether a calendar is connected, and as whom. syncCalendar and disconnectCalendar
         were declared and the one read that says whether either applies was not: a peer (the
         native app, TODO §10 H3) had to try a sync to learn. Connecting stays an OAuth
         redirect in the browser and is not declared. */
      id: 'calendarStatus', label: 'A calendar connection', path: '/auth/:provider/status',
      cardinality: 'one',
      filters: [{ name: 'provider', type: 'enum', label: 'Provider', enum: ['google', 'outlook', 'icloud'], computed: true }],
      item: [
        { name: 'connected', type: 'boolean', label: 'A credential is stored for this provider' },
        { name: 'email',     type: 'string',  label: 'The account it is connected as (null: none)' },
      ],
    },
    {
      id: 'routineMetric', label: "A routine's goal metric", path: '/routines/:id/metric',
      cardinality: 'one',
      filters: [],
      item: [
        { name: 'id',      type: 'number' },
        { name: 'title',   type: 'string' },
        { name: 'goal_id', type: 'ref', ref: 'beigeboard.items', label: 'The goal it contributes to' },
        { name: 'metric',  type: 'json', label: '{measure, step, unit, label, target, value, pct, window, from}', schema: 'beigeboard.routineVocabulary' },
      ],
      doc: 'What this routine is measured by, and where it currently stands.',
    },
    {
      id: 'routineSeries', label: "A routine's performance series", path: '/routines/:id/series',
      cardinality: 'one',
      item: [
        { name: 'id',      type: 'number' },
        { name: 'title',   type: 'string' },
        { name: 'measure', type: 'string' },
        { name: 'steps',   type: 'json', label: 'Per step: {key, title, points[]}', schema: 'beigeboard.routineVocabulary' },
      ],
      filters: [
        { name: 'weeks',   type: 'number', label: 'How many weeks back', computed: true },
        { name: 'measure', type: 'enum',   label: 'What each point measures (default load)', enum: ['load', 'target', 'sets', 'volume'], computed: true },
        { name: 'step',    type: 'string', label: 'One step, by its key (default: every step)', computed: true },
      ],
      doc: 'Prescribed against performed over time — the series the charts read, and the '
        + 'same shape the variance analysis consumes.',
    },
    {
      id: 'routinePreview', label: 'What the next occurrences would be', path: '/routines/:id/preview',
      cardinality: 'one',
      item: [
        { name: 'id',       type: 'number' },
        { name: 'title',    type: 'string' },
        { name: 'from',     type: 'number', label: 'The first cycle shown' },
        { name: 'cycles',   type: 'number' },
        { name: 'summary',  type: 'string' },
        { name: 'warnings', type: 'json', label: 'The lint, as {path, code, message}', schema: 'beigeboard.routineVocabulary' },
        { name: 'sessions', type: 'json', label: 'One rendered prescription per occurrence', schema: 'beigeboard.routineVocabulary' },
      ],
      filters: [
        { name: 'today',  type: 'date',   label: "The caller's local day", computed: true },
        { name: 'cycles', type: 'number', label: 'How many sessions (1–52; default 8)', computed: true },
        { name: 'from',   type: 'number', label: 'The first cycle (default: the one after the last completed)', computed: true },
      ],
      doc: 'The occurrences the current rules WOULD mint, without minting them — how an '
        + 'author checks a cadence before committing to it.',
    },
    {
      id: 'routineRevisions', ai: false, label: "A routine's revision history", path: '/routines/:id/revisions',
      cardinality: 'one',
      filters: [],
      item: [
        { name: 'id',        type: 'number' },
        { name: 'current',   type: 'number', label: 'The version in force' },
        { name: 'revisions', type: 'json', label: 'Newest first', item: [
          { name: 'version',    type: 'number' },
          { name: 'current',    type: 'boolean' },
          { name: 'summary',    type: 'string' },
          { name: 'note',       type: 'string' },
          { name: 'created_at', type: 'string' },
        ] },
      ],
      doc: 'Every committed version of the routine document, newest first.',
    },
    {
      id: 'routineVocabulary', ai: false, label: 'The routine authoring vocabulary', path: '/routines/vocabulary',
      cardinality: 'one',
      filters: [],
      doc: 'Every cadence, progression, unit and field a routine document may use — the '
        + 'machine-readable half of the authoring contract. A GUI builds its pickers from '
        + 'this; an AI author validates against it before submitting.',
    },
    {
      id: 'routinePrompt', ai: false, label: 'The generated routine-authoring prompt', path: '/routines/prompt',
      cardinality: 'one',
      filters: [],
      item: [
        { name: 'spec_version',  type: 'number' },
        { name: 'library_count', type: 'number', label: 'Library entries spliced into the prompt' },
        { name: 'target',        type: 'string', label: 'The import endpoint the prompt names' },
        { name: 'text',          type: 'text',   label: 'The prompt, as markdown' },
      ],
      doc: 'The authoring instructions, GENERATED from the vocabulary above so the prose and '
        + 'the enum can never disagree (Documentation/agents/ROUTINE_PROMPT.md is this output, '
        + 'checked in and gated by check:routine).',
    },
  ],
};

/* ── D6 / XC-2: the ACTIVITY contract ─────────────────────────────────────────────
   ⚠️ BeigeBoard's record of what the user did is NOT a ledger table. It is two
   columns on a wide `items` row — `started_at` (the moment a session card was first
   touched, written once by the UI and never overwritten) and `completed_at` (stamped
   by a trigger when `completed` goes 0→1). See src/item-fields.js for why each is
   shaped the way it is.

   That difference is exactly why the answer to XC-2 is a DECLARED SHAPE and not a
   shared table. A common `activity` table would have meant migrating these two
   columns into it and inventing a row for something that is honestly an attribute of
   an item — replacing a truthful schema with a uniform one. Instead BeigeBoard keeps
   its columns and merely ANSWERS in the common shape.

   One item can yield TWO events, so the read is a UNION and the event ids carry the
   verb (`items:41:start`, `items:41:complete`) — ids must be unique within the app or
   the merged feed cannot de-duplicate.

   `ms` is null throughout, deliberately. `completed_at - started_at` is available and
   tempting, but the contract's `ms` means time ACTUALLY spent (KourOS's ledgers both
   exclude paused time), and elapsed wall-clock is a different number wearing the same
   name. A routine session left open overnight would report sixteen hours of training. */
const ACTIVITY = defineActivity({
  app: 'beigeboard',
  kinds: [
    { id: 'start',    label: 'Started',   verb: 'started' },
    { id: 'complete', label: 'Completed', verb: 'completed' },
  ],
  read(db, userId, { since, until, limit }) {
    /* Each leg carries a literal `verb` column. Without it the union loses which
       column a row came from — `at` alone cannot say, because a session started and
       completed in the same millisecond would be indistinguishable, and both rows
       carry the same id. The window clause is built once and applied to BOTH legs;
       filtering only one would silently return unbounded rows from the other. */
    const leg = (col, verb) => {
      const where = ['user_id = ?', `${col} IS NOT NULL`];
      if (since) where.push(`${col} > ?`);
      if (until) where.push(`${col} < ?`);
      return `SELECT id, title, ${col} AS at, '${verb}' AS verb FROM items WHERE ${where.join(' AND ')}`;
    };
    const args = [userId];
    if (since) args.push(since);
    if (until) args.push(until);
    const rows = db
      .prepare(
        `${leg('started_at', 'start')} UNION ALL ${leg('completed_at', 'complete')}`
        + ' ORDER BY at DESC LIMIT ?',
      )
      .all(...args, ...args, limit);
    return rows.map((r) => ({
      id: `items:${r.id}:${r.verb}`,
      kind: r.verb,
      at: canonicalTime(r.at),
      ref: extRef('beigeboard', r.id),
      label: r.title || null,
      // See the note above: elapsed wall-clock is not "time actually spent".
      ms: null,
      // Only a `complete` event asserts completion. A `start` gets null — "this act
      // has no notion of finishing" — rather than false, which would read as
      // "started and did not finish" for every session ever begun.
      completed: r.verb === 'complete' ? true : null,
    }));
  },
});

module.exports = { CAPABILITIES, DATASETS, ITEM_SHAPE, ACTIVITY, EXT_REFS };
