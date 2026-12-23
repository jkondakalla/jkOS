'use strict';
// LazurOS — the suite's AI. A small queue in front of a model that runs on another computer.
//
// This server runs no model and holds no key. It takes a question from a signed-in person,
// sends it to OLLAMA_URL (the gate on the PC with the graphics card) and keeps the answer
// for them. It writes to no other app: a proposed task reaches a board only when the person
// adds it, with their own session (BeigeBoard's importItems).
const express = require('express');
const path = require('path');
const cookieParser = require('cookie-parser');
const {
  weaveAuth, weaveWriteGate, healthHandler, serveCapabilities, serveDatasets,
  buildItemFilters, filterSpec, pageLimit, withIdempotency, idempotencyKeyOf, idempotencyKeyError,
  callerDay, callerZone, zonedParts,
} = require('@jkos/weave/server');
const { resolveIssuer } = require('@jkos/auth-middleware');
const { CAPABILITIES, DATASETS, ACTIVITY, LIMITS, MODELS, labelOf } = require('./docs');
const { openDb } = require('./src/db');
const { createOllama } = require('./src/ollama');
const { createQueue } = require('./src/queue');
const { readDatasets } = require('./src/widget');

const PORT = process.env.PORT || 3012;
const DB_PATH = process.env.DB_PATH || path.join(__dirname, 'lazuros.db');
const MODEL_FOR = {
  standard: process.env.LAZUROS_MODEL || 'qwen3.5:9b',
  uncensored: process.env.LAZUROS_UNCENSORED_MODEL || '',
};
const UNCENSORED_ROLES = (process.env.LAZUROS_UNCENSORED_ROLES || 'admin').split(',').map((s) => s.trim()).filter(Boolean);

const ollama = createOllama({
  url: process.env.OLLAMA_URL,
  tasks: () => queue.tasks(),
  timeoutMs: Number(process.env.LAZUROS_TIMEOUT_MS) || 6 * 60_000,   // a model load and a long answer
});
const db = openDb(DB_PATH);
const queue = createQueue({ db, ollama, models: MODEL_FOR, retryMs: Number(process.env.LAZUROS_RETRY_MS) || undefined });

const app = express();
app.set('trust proxy', 1);
app.disable('x-powered-by');
app.use(cookieParser());

/* Health is public and polled, so it never costs a request to the PC more than twice a
   minute. A PC that is in use is a normal state, not a fault. */
let compute = { at: 0, state: null };   // `state` is the promise, so probes that arrive together share one
function computeState() {
  if (Date.now() - compute.at > 30_000) compute = { at: Date.now(), state: ollama.state() };
  return compute.state;
}
const DEGRADED = { unconfigured: 'no AI computer set', unreachable: 'AI computer unreachable' };
app.get('/health', healthHandler('lazuros', async () => {
  const state = await computeState();
  return { compute: state, ...(DEGRADED[state] ? { degraded: DEGRADED[state] } : {}) };
}));

app.get('/api/capabilities', serveCapabilities(CAPABILITIES));
app.get('/api/datasets', serveDatasets(DATASETS));

/* Everything below needs a signed-in person. The body is read only after that. */
app.use('/api', weaveAuth({
  publicKey: (process.env.JKOS_AUTH_PUBLIC_KEY || '').trim(),
  jwksUri: (process.env.JKOS_AUTH_JWKS_URI || '').trim(),
  issuer: resolveIssuer(),
}));
app.use('/api', weaveWriteGate({ scope: 'lazuros:write' }));
app.use('/api', express.json({ limit: '256kb' }));

const refuse = (res, status, code, error) => res.status(status).json({ error, code });

const ROLES = ['system', 'user', 'assistant', 'tool'];
const isConversation = (v) => Array.isArray(v) && v.length > 0 && v.length <= 200 && v.every((m) => ROLES.includes(m?.role) && typeof m.content === 'string');

/** The capability's own fields, checked: { input } or { error }. */
function readInput(cap, body) {
  const input = {};
  for (const f of cap.body) {
    if (f.name === 'idempotency_key') continue;
    const v = body?.[f.name];
    if (f.type === 'text') {
      if (typeof v !== 'string' || !v.trim()) return { error: `${f.name} is required` };
      if (v.length > f.max) return { error: `${f.name} is ${v.length} characters; the limit is ${f.max}` };
      input[f.name] = v.trim();
    } else if (f.name === 'model') {
      const model = v ?? 'standard';
      if (!MODELS.includes(model)) return { error: `model must be one of: ${MODELS.join(', ')}` };
      input.model = model;
    } else if (f.name === 'messages') {
      if (!isConversation(v)) return { error: 'messages must be a list of { role, content }' };
      if (JSON.stringify(v).length > LIMITS.converse) return { error: `the conversation is over the limit of ${LIMITS.converse} characters` };
      input.messages = v;
    } else if (f.name === 'tools') {
      if (!Array.isArray(v) || v.length > 16 || !v.every((t) => t?.type === 'function' && typeof t.function?.name === 'string')) return { error: 'tools must list at most 16 function schemas' };
      input.tools = v;
    } else if (f.name === 'datasets') {
      const datasets = readDatasets(v);
      if (!datasets) return { error: 'datasets must list the declared data a widget may show: [{ app, dataset, label, fields: [{ name, type }] }]' };
      input.datasets = datasets;
    }
  }
  return { input };
}

function ask(cap) {
  return (req, res) => {
    if (!ollama.configured) return refuse(res, 503, 'NOT_CONFIGURED', 'No AI computer is set up yet.');
    const { input, error } = readInput(cap, req.body);
    if (error) return refuse(res, 400, 'INVALID_INPUT', error);
    if (input.model === 'uncensored') {
      if (!UNCENSORED_ROLES.includes(req.user.role)) return refuse(res, 403, 'FORBIDDEN', 'Your account cannot use the uncensored model.');
      if (!MODEL_FOR.uncensored) return refuse(res, 503, 'NOT_CONFIGURED', 'No uncensored model is set up.');
    }
    const keyError = idempotencyKeyError(req.body);
    if (keyError) return refuse(res, 400, 'INVALID_INPUT', keyError);

    const zone = callerZone(req);
    const when = { day: callerDay(req), time: `${zonedParts(new Date(), zone).time}${zone ? '' : ' UTC'}` };
    const userId = req.user.sub;
    const FULL = Symbol('full');
    let out;
    try {
      out = withIdempotency(db, {
        scope: `lazuros.${cap.id}`, userId, key: idempotencyKeyOf(req.body),
        write() {
          if (queue.room(userId) <= 0) throw FULL;   // thrown, so a refusal is not remembered under the key
          return { status: 202, body: { job_id: queue.add(userId, cap.id, { input, when }) } };
        },
      });
    } catch (e) {
      if (e === FULL) return refuse(res, 429, 'TOO_MANY_JOBS', `You already have ${queue.MAX_OPEN} questions waiting. Try again when some are done.`);
      throw e;
    }
    if (out.replayed) res.set('Idempotent-Replay', 'true');
    res.status(out.status).json(out.body);
    queue.drain();
  };
}

const door = Object.fromEntries(CAPABILITIES.capabilities.map((c) => [c.id, c]));
app.post('/api/query', ask(door.query));
app.post('/api/parse-task', ask(door['parse-task']));
app.post('/api/breakdown-goal', ask(door['breakdown-goal']));
app.post('/api/parse-document', ask(door['parse-document']));
app.post('/api/widget-generate', ask(door['widget-generate']));
app.post('/api/write-report', ask(door['write-report']));
app.post('/api/converse', ask(door.converse));

/* Your own jobs, newest first. Someone else's id answers as one that does not exist. */
const JOB_FILTERS = filterSpec(DATASETS.datasets[0].filters);
app.get('/api/jobs', (req, res) => {
  const { where, params } = buildItemFilters(req.query, JOB_FILTERS, { base: ['user_id = ?'], baseParams: [String(req.user.sub)] });
  const rows = db.prepare(`SELECT id, capability, status, result, model, error, created_at, updated_at FROM jobs WHERE ${where}
                           ORDER BY created_at DESC, rowid DESC LIMIT ?`).all(...params, pageLimit(req.query.limit));
  res.json(rows.map((r) => ({ ...r, label: labelOf(r.capability), result: r.result ? JSON.parse(r.result) : null })));
});

app.delete('/api/jobs/:id', (req, res) => {
  const { changes } = db.prepare('DELETE FROM jobs WHERE id = ? AND user_id = ?').run(req.params.id, String(req.user.sub));
  if (!changes) return refuse(res, 404, 'NOT_FOUND', 'No such job');
  res.json({ ok: true });
});

ACTIVITY.mount(app, db);

app.use((_req, res) => refuse(res, 404, 'NOT_FOUND', 'Not found'));
app.use((err, _req, res, _next) => {
  if (err.type === 'entity.too.large') return refuse(res, 413, 'TOO_LARGE', 'That is too much text for one question.');
  if (err.type === 'entity.parse.failed') return refuse(res, 400, 'INVALID_INPUT', 'The body is not JSON.');
  console.error('[lazuros]', err);
  refuse(res, 500, 'INTERNAL', 'Something went wrong in LazurOS.');
});

queue.recover();
app.listen(PORT, () => {
  console.log(`LazurOS on :${PORT}, asking ${process.env.OLLAMA_URL || 'nobody (OLLAMA_URL is not set)'}`);
  queue.drain();
});
