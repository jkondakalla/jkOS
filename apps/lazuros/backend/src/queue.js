'use strict';
// queue.js — the jobs, and the one worker that runs them, in this process.
//
// One at a time on purpose: the graphics card holds one model, and two questions at once
// would only take turns more slowly. Whoever was answered longest ago goes next, so one
// person's long list does not hold up the household.
//
// While the PC is in use, restarting or off, everything stays in line as WAITING.
const { randomUUID } = require('node:crypto');
const { SQL_NOW, canonicalTime } = require('@jkos/weave/server');
const { RUN } = require('./run');
const { ComputeError, ComputeAway } = require('./ollama');
const { labelOf } = require('../docs');

const OPEN = "('PENDING', 'WAITING', 'IN_PROGRESS')";
const MAX_OPEN = 10;          // waiting jobs per person
const MAX_ATTEMPTS = 2;       // a job that was running when the server stopped twice is given up
const WAIT_HOURS = 12;        // how long a question waits for the PC
const KEEP_DAYS = 30;
const PRUNE_EVERY_MS = 6 * 3600_000;

function createQueue({ db, ollama, models, retryMs = 10_000 }) {
  const q = {
    open: db.prepare(`SELECT count(*) AS n FROM jobs WHERE user_id = ? AND status IN ${OPEN}`),
    add: db.prepare('INSERT INTO jobs (id, user_id, capability, payload) VALUES (?, ?, ?, ?)'),
    line: db.prepare(`SELECT capability, status FROM jobs WHERE status IN ${OPEN} ORDER BY created_at, rowid`),
    next: db.prepare(`
      SELECT * FROM jobs AS j WHERE status IN ('PENDING', 'WAITING')
      ORDER BY (SELECT max(updated_at) FROM jobs WHERE user_id = j.user_id AND status IN ('DONE', 'FAILED')) NULLS FIRST, created_at, rowid
      LIMIT 1`),
    start: db.prepare(`UPDATE jobs SET status = 'IN_PROGRESS', model = ?, attempts = attempts + 1, updated_at = ${SQL_NOW} WHERE id = ?`),
    done: db.prepare(`UPDATE jobs SET status = 'DONE', result = ?, updated_at = ${SQL_NOW} WHERE id = ?`),
    failed: db.prepare(`UPDATE jobs SET status = 'FAILED', error = ?, updated_at = ${SQL_NOW} WHERE id = ?`),
    away: db.prepare(`UPDATE jobs SET status = 'WAITING', updated_at = ${SQL_NOW} WHERE status = 'PENDING'`),
    back: db.prepare(`UPDATE jobs SET status = 'PENDING', updated_at = ${SQL_NOW} WHERE status = 'WAITING'`),
    again: db.prepare(`UPDATE jobs SET status = 'WAITING', attempts = attempts - ?, updated_at = ${SQL_NOW} WHERE id = ?`),
    expire: db.prepare(`UPDATE jobs SET status = 'FAILED', error = 'The AI computer was in use or off for ${WAIT_HOURS} hours.', updated_at = ${SQL_NOW}
                        WHERE status IN ('PENDING', 'WAITING') AND created_at < ?`),
    prune: db.prepare(`DELETE FROM jobs WHERE status IN ('DONE', 'FAILED') AND created_at < ?`),
  };

  function recover() {
    db.prepare(`UPDATE jobs SET status = 'FAILED', error = 'The server restarted twice while this was running.', updated_at = ${SQL_NOW}
                WHERE status = 'IN_PROGRESS' AND attempts >= ?`).run(MAX_ATTEMPTS);
    const { changes } = db.prepare(`UPDATE jobs SET status = 'PENDING', updated_at = ${SQL_NOW} WHERE status = 'IN_PROGRESS'`).run();
    if (changes) console.log(`[lazuros] ${changes} interrupted job(s) back in the queue`);
  }

  let busy = false;
  let lastPrune = 0;
  function prune() {
    if (Date.now() - lastPrune < PRUNE_EVERY_MS) return;
    lastPrune = Date.now();
    q.prune.run(canonicalTime(new Date(lastPrune - KEEP_DAYS * 86400_000).toISOString()));
  }

  /** What is being answered and what is in line, by name only. */
  function tasks() {
    const rows = q.line.all();
    const names = (test) => rows.filter(test).slice(0, 20).map((r) => labelOf(r.capability));
    return { running: names((r) => r.status === 'IN_PROGRESS'), waiting: names((r) => r.status !== 'IN_PROGRESS') };
  }

  /** How many more jobs this person may add. */
  const room = (userId) => MAX_OPEN - q.open.get(String(userId)).n;

  function add(userId, capability, payload) {
    prune();
    const id = randomUUID();
    q.add.run(id, String(userId), capability, JSON.stringify(payload));
    if (busy) void ollama.state();   // the worker is mid-answer: tell the PC about this one now
    return id;
  }

  async function run(job) {
    const { input, when } = JSON.parse(job.payload);
    const model = models[input.model || 'standard'];
    q.start.run(model, job.id);
    try {
      const result = await RUN[job.capability]((o) => ollama.chat({ model, ...o }), input, when);
      if (result.items) result.import_key = `lazuros:${job.id}`;
      q.done.run(JSON.stringify(result), job.id);
    } catch (e) {
      // Turned away at the door: that was no attempt. Gone mid-answer: once more, but not for ever.
      if (e instanceof ComputeAway && (e.refused || job.attempts + 1 < MAX_ATTEMPTS)) { q.again.run(e.refused ? 1 : 0, job.id); return; }
      // A ComputeError is written for the reader. Anything else is this app's bug.
      if (!(e instanceof ComputeError)) console.error(`[lazuros] job ${job.id} (${job.capability}) failed:`, e);
      q.failed.run(e instanceof ComputeError ? e.message : 'Something went wrong in LazurOS.', job.id);
    }
  }

  async function drain() {
    if (busy) return;
    busy = true;
    try {
      let away = false;
      while (q.next.get()) {
        const here = (await ollama.state()) === 'awake';
        if (here && away) q.back.run();
        away = !here;
        if (here) {
          const job = q.next.get();   // read again: it may have been taken back while we looked
          if (job) await run(job);
          continue;
        }
        q.expire.run(canonicalTime(new Date(Date.now() - WAIT_HOURS * 3600_000).toISOString()));
        q.away.run();
        await new Promise((r) => setTimeout(r, retryMs));
      }
    } catch (e) {
      console.error('[lazuros] the worker stopped:', e);
      setTimeout(drain, 5000).unref();
    } finally { busy = false; }
  }

  return { recover, room, add, drain, tasks, MAX_OPEN };
}

module.exports = { createQueue };
