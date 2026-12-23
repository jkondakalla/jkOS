'use strict';
// signals/routes.js — the doors onto the signal ledger. A person's own rows, always scoped to
// the caller; and one admin read of totals that never says who (store.js holds the rules).
const { Router } = require('express');
const { buildItemFilters, filterSpec, pageLimit } = require('@jkos/weave/server');
const { readEvent, MAX_BATCH } = require('./store');

function createSignalsRouter({ store, dataset }) {
  const router = Router();
  const FILTERS = filterSpec(dataset.filters);
  const bad = (res, error) => res.status(400).json({ error, code: 'VALIDATION' });
  const door = (fn) => (req, res) => {
    try { fn(req, res, req.user.sub); }
    catch (e) { console.error('[kouros signals]', e); res.status(500).json({ error: 'Internal error' }); }
  };

  router.get('/api/signals', door((req, res, user) => {
    store.sweepIfDue();
    const { where, params } = buildItemFilters(req.query, FILTERS);
    res.json(store.list(user, { where: where ? ` AND ${where}` : '', params, limit: pageLimit(req.query.limit) }));
  }));

  router.post('/api/signals', door((req, res, user) => {
    const events = req.body?.events;
    if (!Array.isArray(events) || !events.length || events.length > MAX_BATCH) return bad(res, `events must list 1 to ${MAX_BATCH} events`);
    const rows = [];
    for (const [i, e] of events.entries()) {
      const { row, error } = readEvent(e);
      if (error) return bad(res, `events[${i}]: ${error}`);
      rows.push(row);
    }
    store.sweepIfDue();
    res.status(201).json({ recorded: store.record(user, rows), recording: store.settings(user).recording });
  }));

  router.delete('/api/signals', door((_req, res, user) => res.json({ deleted: store.erase(user) })));

  router.get('/api/signals/settings', door((_req, res, user) => res.json(store.settings(user))));
  router.patch('/api/signals/settings', door((req, res, user) => {
    if (typeof req.body?.recording !== 'boolean') return bad(res, 'recording must be true or false');
    res.json(store.setSettings(user, { recording: req.body.recording }));
  }));

  router.get('/api/signals/export', door((_req, res, user) => {
    store.sweepIfDue();
    res.set('Content-Disposition', 'attachment; filename="kouros-my-data.json"');
    res.set('Cache-Control', 'no-store');
    res.json(store.everything(user));
  }));

  router.get('/api/signals/totals', door((req, res) => {
    if (req.user.role !== 'admin') return res.status(403).json({ error: 'Admin only', code: 'FORBIDDEN' });
    const month = req.query.month ?? new Date().toISOString().slice(0, 7);
    if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(String(month))) return bad(res, 'month must look like 2026-12');
    store.sweepIfDue();
    res.json(store.totals(String(month)));
  }));

  return router;
}

module.exports = { createSignalsRouter };
