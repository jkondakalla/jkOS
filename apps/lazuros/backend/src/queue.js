'use strict';
// queue.js — the jobs, and the one worker that runs them, in this process.
//
// One at a time on purpose: the graphics card holds one model, and two questions at once
// would only take turns more slowly. Whoever was answered longest ago goes next, so one
// person's long list does not hold up the household.
const { randomUUID } = require('node:crypto');
const { SQL_NOW, canonicalTime } = require('@jkos/weave/server');
const { RUN } = require('./run');
const { ComputeError } = require('./ollama');

const OPEN = "('PENDING', 'WAKING', 'IN_PROGRESS')";
const MAX_OPEN = 10;          // waiting jobs per person
const MAX_ATTEMPTS = 2;       // a job that was running when the server stopped twice is given up
const KEEP_DAYS = 30;
const PRUNE_EVERY_MS = 6 * 3600_000;

function createQueue({ db, ollama, models }) {
  const q = {
    open: db.prepare(`SELECT count(*) AS n FROM jobs WHERE user_id = ? AND status IN ${OPEN}`),
    add: db.prepare('INSERT INTO jobs (id, user_id, capability, payload) VALUES (?, ?, ?, ?)'),
    next: db.prepare(`
      SELECT * FROM jobs AS j WHERE status = 'PENDING'
      ORDER BY (SELECT max(updated_at) FROM jobs WHERE user_id = j.user_id AND status IN ('DONE', 'FAILED')) NULLS FIRST, created_at, rowid
      LIMIT 1`),
    start: db.prepare(`UPDATE jobs SET status = ?, model = ?, attempts = attempts + 1, updated_at = ${SQL_NOW} WHERE id = ?`),
    done: db.prepare(`UPDATE jobs SET status = 'DONE', result = ?, updated_at = ${SQL_NOW} WHERE id = ?`),
    failed: db.prepare(`UPDATE jobs SET status = 'FAILED', error = ?, updated_at = ${SQL_NOW} WHERE id = ?`),
    awake: db.prepare(`UPDATE jobs SET status = 'IN_PROGRESS', updated_at = ${SQL_NOW} WHERE id = ? AND status = 'WAKING'`),
    prune: db.prepare(`DELETE FROM jobs WHERE status IN ('DONE', 'FAILED') AND created_at < ?`),
  };

  function recover() {
    db.prepare(`UPDATE jobs SET status = 'FAILED', error = 'The server restarted twice while this was running.', updated_at = ${SQL_NOW}
                WHERE status IN ('WAKING', 'IN_PROGRESS') AND attempts >= ?`).run(MAX_ATTEMPTS);
    const { changes } = db.prepare(`UPDATE jobs SET status = 'PENDING', updated_at = ${SQL_NOW} WHERE status IN ('WAKING', 'IN_PROGRESS')`).run();
    if (changes) console.log(`[lazuros] ${changes} interrupted job(s) back in the queue`);
  }

  let lastPrune = 0;
  function prune() {
    if (Date.now() - lastPrune < PRUNE_EVERY_MS) return;
    lastPrune = Date.now();
    q.prune.run(canonicalTime(new Date(lastPrune - KEEP_DAYS * 86400_000).toISOString()));
  }

  /** How many more jobs this person may add. */
  const room = (userId) => MAX_OPEN - q.open.get(String(userId)).n;

  function add(userId, capability, payload) {
    prune();
    const id = randomUUID();
    q.add.run(id, String(userId), capability, JSON.stringify(payload));
    return id;
  }

  async function run(job) {
    const { input, when } = JSON.parse(job.payload);
    const model = models[input.model || 'standard'];
    const asleep = (await ollama.state()) === 'asleep';
    q.start.run(asleep ? 'WAKING' : 'IN_PROGRESS', model, job.id);
    // While the PC wakes the question is already on its way; look until it is up.
    let looking = false;
    const watch = asleep && setInterval(async () => {
      if (looking) return;
      looking = true;
      if ((await ollama.state()) === 'awake') { q.awake.run(job.id); clearInterval(watch); }
      looking = false;
    }, 3000);
    try {
      const result = await RUN[job.capability]((o) => ollama.chat({ model, ...o }), input, when);
      if (result.items) result.import_key = `lazuros:${job.id}`;
      q.done.run(JSON.stringify(result), job.id);
    } catch (e) {
      // A ComputeError is written for the reader. Anything else is this app's bug.
      if (!(e instanceof ComputeError)) console.error(`[lazuros] job ${job.id} (${job.capability}) failed:`, e);
      q.failed.run(e instanceof ComputeError ? e.message : 'Something went wrong in LazurOS.', job.id);
    } finally {
      if (watch) clearInterval(watch);
    }
  }

  let busy = false;
  async function drain() {
    if (busy) return;
    busy = true;
    try {
      for (let job; (job = q.next.get());) await run(job);
    } catch (e) {
      console.error('[lazuros] the worker stopped:', e);
      setTimeout(drain, 5000).unref();
    } finally { busy = false; }
  }

  return { recover, room, add, drain, MAX_OPEN };
}

module.exports = { createQueue };
