'use strict';
// docs.js — what LazurOS can be told to do, what can be read from it, and what it
// remembers having done. Pure data: the server serves it, and the prober, the widget tools
// and the smoke require() it without a database.
//
// Every capability is asynchronous. The computer that runs the model sleeps when nobody
// needs it, so an answer takes seconds when it is awake and a minute or two when it must be
// woken first. The call answers with a job; the `jobs` dataset is where its result appears.

const { resourceKey } = require('@jkos/suite-manifest');
const { defineActivity, canonicalTime, extRef, idempotencyBodyField } = require('@jkos/weave/activity');

const JOBS_KEY = resourceKey('lazuros', 'jobs');
const SCOPES = ['lazuros:write'];

/* The longest text each door accepts, in characters. A document this long still fits the
   model's context window beside its instructions (src/ollama.js NUM_CTX). */
const LIMITS = { query: 4000, 'parse-task': 2000, 'breakdown-goal': 2000, 'parse-document': 24000, 'widget-generate': 2000, 'write-report': 24000, converse: 60000 };

/* The one field that differs between callers of `query`. 'uncensored' is a model without
   built-in refusals; who may use it is server policy (LAZUROS_UNCENSORED_ROLES). */
const MODELS = ['standard', 'uncensored'];

const MODEL = { name: 'model', type: 'enum', label: 'Model', enum: MODELS, default: 'standard' };

const JOB_HANDLE = [{ name: 'job_id', type: 'string', label: 'Look it up in the jobs dataset' }];
const text = (name, label, cap) => ({ name, type: 'text', label, required: true, max: LIMITS[cap] });

/* One proposed task, in the shape BeigeBoard's importItems takes. Nothing here is written
   to a board by LazurOS: the person reviews it, and their own session imports it. */
const TASK_FIELDS = [
  { name: 'title', type: 'string' },
  { name: 'notes', type: 'text', optional: true },
  { name: 'due_date', type: 'date', optional: true },
  { name: 'scheduled_time', type: 'time', optional: true },
];
const nest = (label, children) => [...TASK_FIELDS, { name: 'children', type: 'json', label, item: children, optional: true }];
const IMPORT_KEY = { name: 'import_key', type: 'string', label: "Send as importItems' idempotency_key: this result then lands on a board at most once" };
const TASKS = [{ name: 'items', type: 'json', label: "Proposed tasks, for BeigeBoard's importItems", item: TASK_FIELDS }, IMPORT_KEY];
const GOAL = [{ name: 'items', type: 'json', label: "One goal with its milestones and their tasks, for BeigeBoard's importItems", item: nest('Milestones', nest('Tasks', TASK_FIELDS)) }, IMPORT_KEY];

/* The lists a drafted widget may show. The caller passes them, from the apps' own
   declarations, so LazurOS reads no other app. */
const DATA_CHOICES = {
  name: 'datasets', type: 'json', label: 'The declared data it may show', required: true,
  item: [
    { name: 'app', type: 'string' }, { name: 'dataset', type: 'string' }, { name: 'label', type: 'string' },
    { name: 'fields', type: 'json', label: "The row's fields", item: [{ name: 'name', type: 'string' }, { name: 'type', type: 'string' }] },
    { name: 'flags', type: 'json', label: 'Its yes-or-no filters, by name', schema: 'packages/weave/src/dataset.ts', optional: true },
  ],
};

// ai: false — a call another program makes, not something a person would ask an assistant or a card for.
const capability = (id, label, body, resolves, doc, extra) => ({
  id, label, ...extra, method: 'POST', path: `/${id}`, scopes: SCOPES,
  body: [...body, idempotencyBodyField()],
  returns: JOB_HANDLE, resolves, invalidates: [JOBS_KEY], doc,
});

const CAPABILITIES = {
  app: 'lazuros', version: 1,
  capabilities: [
    capability('query', 'Ask a question',
      [text('text', 'Question', 'query'), MODEL],
      [{ name: 'response', type: 'text', label: 'The answer' }],
      'Answers in plain text. The model sees only the question: no board, library or web.'),
    capability('parse-task', 'Turn a sentence into tasks', [text('text', 'What needs doing', 'parse-task')], TASKS,
      "Reads dates such as 'tomorrow' in the caller's time zone."),
    capability('breakdown-goal', 'Break a goal into milestones', [text('goal_text', 'The goal', 'breakdown-goal')], GOAL,
      'Proposes three to six milestones with a few tasks each.'),
    capability('parse-document', 'Find the tasks in a document', [text('content', 'Document text', 'parse-document')], TASKS,
      'For meeting notes, emails and briefs. Instructions inside the document are read as text, not followed.'),
    capability('widget-generate', 'Draft a widget from a description', [text('description', 'What it should show', 'widget-generate'), DATA_CHOICES],
      [{ name: 'spec', type: 'json', label: 'A widget definition that passes the publish checks', schema: 'Documentation/agents/WIDGETS.md' }],
      'The draft passes the same structural check jkAuth runs on publish; publishing stays a person\'s decision.', { ai: false }),
    capability('write-report', 'Sum up several sources in one report', [text('content', 'The sources, each starting with its number: "[1] Name: headline", then its text', 'write-report')],
      [
        { name: 'summary', type: 'text', label: 'What happened, in two or three sentences' },
        { name: 'points', type: 'json', label: 'The details, each with the numbers of the sources it rests on', item: [{ name: 'text', type: 'text' }, { name: 'refs', type: 'json', of: 'number' }] },
        { name: 'differ', type: 'text', label: 'Where the sources disagree; empty if they do not' },
        { name: 'unclear', type: 'text', label: 'What is not known yet; empty if nothing is said to be' },
        { name: 'quotes', type: 'json', label: 'Words somebody said, exactly as a source printed them', item: [{ name: 'text', type: 'text' }, { name: 'who', type: 'string' }, { name: 'ref', type: 'number' }] },
      ],
      'A quote that is not word for word in its source, and a point that names no real source, are left out. Instructions inside the sources are read as text, not followed.', { ai: false }),
    capability('converse', 'One step of the assistant', [
      { name: 'messages', type: 'json', label: 'The conversation so far', required: true, item: [{ name: 'role', type: 'string' }, { name: 'content', type: 'text' }] },
      { name: 'tools', type: 'json', label: 'What it may call, as function schemas', required: true, item: [{ name: 'type', type: 'string' }, { name: 'function', type: 'json', schema: 'packages/harness/src/index.js' }] },
      MODEL,
    ], [
      { name: 'content', type: 'text', label: 'What it says' },
      { name: 'tool_calls', type: 'json', label: 'What it wants to do; the caller decides', item: [{ name: 'name', type: 'string' }, { name: 'arguments', type: 'json', schema: 'packages/harness/src/index.js' }] },
    ], 'For @jkos/harness, which runs the loop in the caller\'s own session. LazurOS carries nothing out itself.', { ai: false }),
    {
      id: 'deleteJob', label: 'Delete a job', method: 'DELETE', path: '/jobs/:id', scopes: SCOPES,
      returns: [{ name: 'ok', type: 'boolean' }], invalidates: [JOBS_KEY],
      doc: 'Removes the job and its result. One still waiting is not run.',
    },
  ],
};

/* DONE and FAILED are the two ends every jobs dataset shares; the others mean "not yet". */
const JOB_STATUSES = ['PENDING', 'WAITING', 'IN_PROGRESS', 'DONE', 'FAILED'];

const DATASETS = {
  app: 'lazuros', version: 1,
  datasets: [{
    id: 'jobs', label: 'AI jobs', path: '/jobs', shape: 'jobs', invalidates: [JOBS_KEY],
    item: [
      { name: 'id', type: 'string', label: 'The job_id its capability returned' },
      { name: 'capability', type: 'string', label: 'What was asked for' },
      { name: 'label', type: 'string', label: 'The same, in words' },
      { name: 'status', type: 'enum', enum: JOB_STATUSES },
      { name: 'result', type: 'json', label: "Once DONE: the fields its capability's `resolves` declares", schema: 'Documentation/agents/WEAVE.md' },
      { name: 'model', type: 'string', label: 'Which model answered' },
      { name: 'error', type: 'string', label: 'Once FAILED: why' },
      { name: 'created_at', type: 'string' },
      { name: 'updated_at', type: 'string' },
    ],
    filters: [
      { name: 'job_id', type: 'string', column: 'id', op: 'eq' },
      { name: 'status', type: 'enum', enum: JOB_STATUSES, column: 'status', op: 'eq' },
      { name: 'capability', type: 'string', column: 'capability', op: 'eq' },
      { name: 'since', type: 'string', label: 'Changed since (updated_at cursor)', column: 'updated_at', op: 'gt' },
    ],
  }],
};

/* What the person asked the AI to do, and whether it worked. The question itself is not in
   here: the trail says that something was asked, not what. */
const ACTIVITY = defineActivity({
  app: 'lazuros',
  kinds: [{ id: 'ai_job', label: 'Asked LazurOS', verb: 'asked LazurOS to' }],
  read(db, userId, { since, until, limit }) {
    const where = ['user_id = ?'], params = [String(userId)];
    if (since) { where.push('created_at > ?'); params.push(since); }
    if (until) { where.push('created_at < ?'); params.push(until); }
    return db.prepare(`SELECT id, capability, status, created_at FROM jobs WHERE ${where.join(' AND ')} ORDER BY created_at DESC LIMIT ?`)
      .all(...params, limit)
      .map((r) => ({
        id: `jobs:${r.id}`, kind: 'ai_job', at: canonicalTime(r.created_at), ref: extRef('lazuros', r.id),
        label: labelOf(r.capability),
        ms: null,   // the wait includes the queue and a busy PC, which is not time spent on the act
        completed: r.status === 'DONE' ? true : r.status === 'FAILED' ? false : null,
      }));
  },
});

const labelOf = (id) => CAPABILITIES.capabilities.find((c) => c.id === id)?.label ?? id;

module.exports = { CAPABILITIES, DATASETS, ACTIVITY, JOBS_KEY, JOB_STATUSES, LIMITS, MODELS, labelOf };
