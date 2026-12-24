'use strict';
// desk.js — keeps the stories current. No scheduler in this suite (a standing decision): a reader
// arriving more than FRESH_MS after the last round starts the next one, and waits for it only briefly.
const { createHash } = require('node:crypto');
const { SOURCES, BY_ID, OPEN, repute } = require('./sources');
const { readFeed, isHeadline } = require('./feeds');
const { pictureHost } = require('./pictures');
const { cluster, keepIds, tell, weight, side, WINDOW_MS } = require('./stories');

const FRESH_MS = 10 * 60_000, KEEP_MS = 7 * 86_400_000, PATIENCE_MS = 6000, AT_ONCE = 16;

const pool = { left: 0, center: 0, right: 0 };
for (const s of SOURCES) { const k = side(s.lean); if (k) pool[k]++; }
const table = { lean: (id) => BY_ID.get(id)?.lean ?? null, repute, nameOf: (id) => BY_ID.get(id)?.name ?? id, pool, isOpen: (id) => id in OPEN, pictured: (a) => pictureHost(a.source, a.picture) };

function createDesk({ db, feedsBase }) {
  const q = {
    feed: db.prepare('SELECT * FROM feeds WHERE url = ?'),
    fed: db.prepare('INSERT INTO feeds (url, etag, modified, ok_at, problem) VALUES (@url, @etag, @modified, @ok_at, @problem) ON CONFLICT(url) DO UPDATE SET etag = @etag, modified = @modified, ok_at = coalesce(@ok_at, ok_at), problem = @problem'),
    add: db.prepare(`INSERT INTO articles (id, source, section, title, summary, url, at, picture) VALUES (@id, @source, @section, @title, @summary, @url, @at, @picture)
                     ON CONFLICT(id) DO UPDATE SET url = excluded.url, section = coalesce(section, excluded.section), picture = excluded.picture, summary = CASE WHEN excluded.summary = '' THEN summary ELSE excluded.summary END`),
    recent: db.prepare('SELECT * FROM articles WHERE at > ? ORDER BY at, id'),
    story: db.prepare('UPDATE articles SET story = ? WHERE id = ? AND story IS NOT ?'),
  };
  let stories = [], at = 0, round = null;

  function arrange() {
    const groups = keepIds(cluster(q.recent.all(Date.now() - WINDOW_MS).filter((a) => BY_ID.has(a.source) && (!BY_ID.get(a.source).google || isHeadline(a.title)))));
    db.transaction(() => { for (const g of groups) for (const a of g.articles) q.story.run(g.id, a.id, g.id); })();
    const now = Date.now();
    stories = groups.map((g) => tell(g, table)).map((s) => ({ ...s, weight: weight(s, now) })).sort((a, b) => b.weight - a.weight);
  }

  async function readAll() {
    const jobs = SOURCES.flatMap((s) => s.feeds.map((f, i) => ({ ...f, source: s.id, get: feedsBase ? `${feedsBase}/${s.id}/${i}` : f.url })));
    let ok = 0;
    const one = async (f) => {
      const was = q.feed.get(f.url);
      try {
        const r = await readFeed(f.get, was ?? {});
        ok++;
        if (r.same) return q.fed.run({ ...was, ok_at: Date.now(), problem: null });
        db.transaction(() => {
          // One outlet, one headline, one article: the same piece in two of its feeds counts once.
          for (const a of r.articles) q.add.run({ ...a, source: f.source, section: f.section, id: createHash('sha256').update(`${f.source}\n${a.title.toLowerCase()}`).digest('hex').slice(0, 16) });
          q.fed.run({ url: f.url, etag: r.etag ?? null, modified: r.modified ?? null, ok_at: Date.now(), problem: null });
        })();
      } catch (e) { q.fed.run({ url: f.url, etag: null, modified: null, ok_at: null, problem: String(e.message).slice(0, 120) }); }
    };
    await Promise.all(Array.from({ length: AT_ONCE }, async () => { for (let f; (f = jobs.shift());) await one(f); }));
    const old = Date.now() - KEEP_MS;
    db.prepare('DELETE FROM articles WHERE at < ?').run(old);
    db.prepare('DELETE FROM reports WHERE story NOT IN (SELECT story FROM articles WHERE story IS NOT NULL)').run();
    if (ok) at = Date.now();   // with no network at all, the next reader tries again
    arrange();
  }

  /** The stories, best first. */
  async function read() {
    if (Date.now() - at > FRESH_MS) round ??= readAll().catch((e) => console.error('[angelos] round failed:', e)).finally(() => { round = null; });
    if (round) await Promise.race([round, new Promise((r) => setTimeout(r, stories.length ? PATIENCE_MS : 20_000))]);
    return stories;
  }

  arrange();   // what was known before a restart is shown while the first round runs
  const failing = () => db.prepare('SELECT count(*) AS n FROM feeds WHERE problem IS NOT NULL').get().n;
  return { read, find: (id) => stories.find((s) => s.id === id), table, updated: () => at, failing, feeds: SOURCES.reduce((n, s) => n + s.feeds.length, 0) };
}

module.exports = { createDesk, table };
