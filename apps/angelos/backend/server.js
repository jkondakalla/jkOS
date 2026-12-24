'use strict';
// AngelOS — the news, summed up. (Greek ángelos: a messenger.)
//
// It reads the public feeds of about eighty outlets, works out which articles are about the same
// event, and keeps one report per story made from its most reputable coverage. There is no feed of
// one outlet's choosing, and this server fetches a story's picture itself: a reader's device talks
// to AngelOS alone until they open an article. It does not record what anyone reads.
const express = require('express');
const path = require('node:path');
const cookieParser = require('cookie-parser');
const { weaveAuth, weaveWriteGate, healthHandler, serveCapabilities, serveDatasets, serveSpa, pageLimit } = require('@jkos/weave/server');
const { resolveIssuer, resolveCookieName } = require('@jkos/auth-middleware');
const { CAPABILITIES, DATASETS, VIEWS, SECTIONS } = require('./docs');
const { openDb } = require('./src/db');
const { createDesk } = require('./src/desk');
const { createPictures } = require('./src/pictures');
const { createReports } = require('./src/reports');
const { mentions, side } = require('./src/stories');

const PORT = process.env.PORT || 3014;
const BRIEF = 6;   // the stories whose reports are readied together

const db = openDb(process.env.DB_PATH || path.join(__dirname, 'angelos.db'));
const desk = createDesk({ db, feedsBase: process.env.ANGELOS_FEEDS_BASE });
const { ANGELOS_FEEDS_BASE: pretend } = process.env;   // the smoke's own outlets
const pictures = createPictures(pretend && ((url, o) => fetch(`${pretend}/picture?${encodeURIComponent(url)}`, o)));
const reports = createReports({ db, table: desk.table, lazurosUrl: (process.env.LAZUROS_URL || '').trim().replace(/\/+$/, '') });

const app = express();
app.set('trust proxy', 1);
app.disable('x-powered-by');
app.use(cookieParser());
app.get('/health', healthHandler('angelos', async () => {
  const bad = desk.failing();
  return bad > desk.feeds / 3 ? { degraded: `${bad} of ${desk.feeds} feeds are failing` } : {};
}));
app.get('/api/capabilities', serveCapabilities(CAPABILITIES));
app.get('/api/datasets', serveDatasets(DATASETS));

const refuse = (res, status, code, error) => res.status(status).json({ error, code });
app.use('/api', weaveAuth({ publicKey: (process.env.JKOS_AUTH_PUBLIC_KEY || '').trim(), jwksUri: (process.env.JKOS_AUTH_JWKS_URI || '').trim(), issuer: resolveIssuer() }));
app.use('/api', weaveWriteGate({ scope: 'angelos:write' }));
// A form on another site can post without asking the browser first, but not as JSON.
app.use('/api', (req, res, next) => (req.method === 'GET' || req.is('application/json') ? next() : refuse(res, 415, 'INVALID_INPUT', 'Send JSON.')), express.json({ limit: '8kb' }));

/** The person's own session, passed on to LazurOS when they ask for a report and to nobody else. */
const sessionOf = (req) => req.cookies?.[resolveCookieName()] || /^Bearer (.+)$/.exec(req.headers.authorization ?? '')?.[1] || null;

const iso = (ms) => new Date(ms).toISOString();
function row(s) {
  const r = reports.saved(s.id);
  return {
    id: s.id, title: s.title, summary: (r?.how === 'written' && r.summary) || s.summary, url: s.url, source: s.source, at: iso(s.at), first_at: iso(s.first_at),
    section: s.section, sources: s.sources, left: s.left, center: s.center, right: s.right, missed: s.missed, picture: s.picture?.name ?? null, report: r?.how === 'written',
  };
}
function settings(user) {
  const r = db.prepare('SELECT topics, ai FROM settings WHERE user_id = ?').get(String(user));
  return { topics: JSON.parse(r?.topics ?? '[]'), ai: r ? r.ai === 1 : true, ai_ready: reports.ai };
}

app.get('/api/stories', async (req, res) => {
  const view = req.query.view ?? 'top';
  if (!VIEWS.includes(view)) return refuse(res, 400, 'INVALID_INPUT', `view must be one of: ${VIEWS.join(', ')}`);
  let list = await desk.read();
  if (view === 'latest') list = [...list].sort((a, b) => b.at - a.at);
  else if (view === 'missed') list = list.filter((s) => s.missed);
  else if (view === 'following') { const { topics } = settings(req.user.sub); list = list.filter((s) => topics.some((t) => mentions(s, t))); }
  else if (SECTIONS.includes(view)) list = list.filter((s) => s.section === view);
  if (typeof req.query.q === 'string' && req.query.q.trim()) list = list.filter((s) => mentions(s, req.query.q.slice(0, 100)));
  res.json(list.slice(0, pageLimit(req.query.limit)).map(row));
});

// Bytes from an outlet, so nothing in them may run and nothing may guess they are something else.
app.get('/api/picture/:id', async (req, res) => { // app-private: image bytes, not a dataset; the stories dataset's `picture` says which stories have one
  const p = desk.find(req.params.id)?.picture, got = p && await pictures.read(p);
  if (!got) return refuse(res, p ? 502 : 404, p ? 'UPSTREAM' : 'NOT_FOUND', p ? 'The outlet did not send its picture.' : 'That story has no picture.');
  res.set({ 'Content-Type': got.type, 'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "default-src 'none'; sandbox", 'Cache-Control': 'private, max-age=86400' }).send(got.body);
});

app.get('/api/report/:id', async (req, res) => {
  const s = (await desk.read()).find((x) => x.id === req.params.id);
  if (!s) return refuse(res, 404, 'NOT_FOUND', 'That story has gone from the news.');
  const { report: _r, ...story } = row(s), r = reports.saved(s.id);
  res.json({
    ...story, summary: r?.summary || story.summary, state: reports.state(s.id),
    how: r?.how ?? null, written_at: r?.written_at ?? null, points: r?.points ?? [], differ: r?.differ ?? '', unclear: r?.unclear ?? '', quotes: r?.quotes ?? [], cited: r?.sources ?? [],
    coverage: s.outlets.map((a) => ({ source: desk.table.nameOf(a.source), side: side(desk.table.lean(a.source)) ?? '', title: a.title, url: a.url, at: iso(a.at) })),
  });
});

app.post('/api/reports', async (req, res) => {
  const all = await desk.read(), id = req.body?.story;
  if (id !== undefined && typeof id !== 'string') return refuse(res, 400, 'INVALID_INPUT', 'story must be an id');
  const due = id === undefined ? all.slice(0, BRIEF) : all.filter((s) => s.id === id);
  if (!due.length && id !== undefined) return refuse(res, 404, 'NOT_FOUND', 'That story has gone from the news.');
  if (req.body?.ai !== undefined && typeof req.body.ai !== 'boolean') return refuse(res, 400, 'INVALID_INPUT', 'ai must be true or false');
  const ai = settings(req.user.sub).ai && req.body?.ai !== false;
  for (const s of due) reports.ask(s, { token: sessionOf(req), ai });
  res.status(202).json({ asked: due.length });
});

app.get('/api/settings', (req, res) => res.json(settings(req.user.sub)));
app.patch('/api/settings', (req, res) => {
  const now = settings(req.user.sub), { topics = now.topics, ai = now.ai } = req.body ?? {};
  if (typeof ai !== 'boolean') return refuse(res, 400, 'INVALID_INPUT', 'ai must be true or false');
  if (!Array.isArray(topics) || topics.length > 30 || !topics.every((t) => typeof t === 'string' && t.trim() && t.length <= 60)) return refuse(res, 400, 'INVALID_INPUT', 'topics must be at most 30 short phrases');
  const clean = [...new Map(topics.map((t) => t.replace(/\s+/g, ' ').trim()).map((t) => [t.toLowerCase(), t])).values()];
  db.prepare('INSERT INTO settings (user_id, topics, ai) VALUES (?, ?, ?) ON CONFLICT(user_id) DO UPDATE SET topics = excluded.topics, ai = excluded.ai').run(String(req.user.sub), JSON.stringify(clean), ai ? 1 : 0);
  res.json(settings(req.user.sub));
});

app.all('/api/*', (_req, res) => refuse(res, 404, 'NOT_FOUND', 'Not found'));
app.use((err, _req, res, next) => {
  if (err.type?.startsWith('entity.')) return refuse(res, 400, 'INVALID_INPUT', 'The body is not JSON.');
  if (res.headersSent) return next(err);
  console.error('[angelos]', err);
  refuse(res, 500, 'INTERNAL', 'Something went wrong in AngelOS.');
});
serveSpa(app, process.env.STATIC_DIR || path.join(__dirname, '..', 'dist'), { express });

app.listen(PORT, () => console.log(`AngelOS on :${PORT}, ${desk.feeds} feeds, reports ${reports.ai ? 'by LazurOS' : 'quoted (LAZUROS_URL is not set)'}`));
