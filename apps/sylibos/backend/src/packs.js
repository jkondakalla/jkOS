'use strict';
// packs.js — a course arrives as a PACK: one JSON document plus its media files.
//
//   {
//     "format":  "sylibos.pack/1",
//     "subject": { "id", "title", "description"? },
//     "course":  { "id", "title", "description"?, "version": <int> },
//     "sources": [{ "id", "title", "url"?, "license", "attribution"? }],
//     "nodes":   [{ "id", "title", "description"? }],               // in course order
//     "items":   [{ "id", "node", "kind", "title", "payload"?, "requires"?: [itemId],
//                   "facets": [{ "id", "name", "requires"?: [facetId],
//                                "exercises": [{ "id", "kind", "prompt"?, "answer" }] }] }],
//     "media":   [{ "sha256", "mime", "file" }]                     // file: relative to the pack
//   }
//
// Nothing here knows a subject. A Chinese pack and an AML pack differ only in content.
// Media are referenced from any `media` key (a sha256 or a list of them) inside an
// item's payload or an exercise's prompt or answer, and stored by content hash, so the
// same recording used by two courses is stored once and never goes stale.
//
// Import is an upsert by id. Rows a newer pack no longer has are RETIRED, never
// deleted: someone's reviews point at them, and the review log is the record.

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { validateExercise } = require('./kinds');

const FORMAT = 'sylibos.pack/1';
const ID_RE = /^[A-Za-z0-9][A-Za-z0-9._:\-À-￿]{0,159}$/u;
const SHA_RE = /^[0-9a-f]{64}$/;
const MIME_RE = /^(audio|image|video|application)\/[a-z0-9.+\-]+$/;

const isObj = (v) => v && typeof v === 'object' && !Array.isArray(v);
const sha256 = (buf) => crypto.createHash('sha256').update(buf).digest('hex');

/** Every sha256 under a `media` key, at any depth. */
function mediaRefs(value, out = new Set()) {
  if (Array.isArray(value)) value.forEach((v) => mediaRefs(v, out));
  else if (isObj(value)) {
    for (const [k, v] of Object.entries(value)) {
      if (k === 'media') [].concat(v).forEach((s) => typeof s === 'string' && out.add(s));
      else mediaRefs(v, out);
    }
  }
  return out;
}

/**
 * Check a pack without touching the database. Returns a list of problems, each a
 * sentence naming where it is; empty means importable.
 * @param {object} pack
 * @param {{ knownMedia?: (sha) => boolean, existing?: { version: number } }} [opts]
 */
function validatePack(pack, { knownMedia = () => false, existing = null } = {}) {
  const errs = [];
  const bad = (m) => { if (errs.length < 200) errs.push(m); };
  if (!isObj(pack)) return ['pack must be a JSON object'];
  if (pack.format !== FORMAT) bad(`format must be "${FORMAT}"`);
  const idOk = (id, where) => { if (typeof id !== 'string' || !ID_RE.test(id)) { bad(`${where}: bad id ${JSON.stringify(id)}`); return false; } return true; };
  const strOk = (s, where, max = 500) => { if (typeof s !== 'string' || !s.trim() || s.length > max) bad(`${where} must be a non-empty string under ${max} characters`); };

  if (!isObj(pack.subject)) bad('subject is required');
  else { idOk(pack.subject.id, 'subject'); strOk(pack.subject.title, 'subject.title'); }
  if (!isObj(pack.course)) bad('course is required');
  else {
    idOk(pack.course.id, 'course');
    strOk(pack.course.title, 'course.title');
    if (!Number.isInteger(pack.course.version) || pack.course.version < 1) bad('course.version must be a positive integer');
    else if (existing && pack.course.version < existing.version) {
      bad(`course.version ${pack.course.version} is older than the imported ${existing.version}`);
    }
  }

  const seen = new Map(); // id → what, across the whole pack
  const claim = (id, what) => {
    if (seen.has(id)) bad(`${what} ${id}: id already used by a ${seen.get(id)}`);
    else seen.set(id, what);
  };

  const sources = Array.isArray(pack.sources) ? pack.sources : [];
  if (!sources.length) bad('sources: list at least one source with its license');
  sources.forEach((s, i) => {
    if (!isObj(s)) return bad(`sources[${i}] must be an object`);
    idOk(s.id, `sources[${i}]`); strOk(s.title, `sources[${i}].title`); strOk(s.license, `sources[${i}].license`, 200);
  });

  const nodes = Array.isArray(pack.nodes) ? pack.nodes : [];
  if (!nodes.length) bad('nodes: a course needs at least one node');
  const nodeIds = new Set();
  nodes.forEach((n, i) => {
    if (!isObj(n)) return bad(`nodes[${i}] must be an object`);
    if (idOk(n.id, `nodes[${i}]`)) { claim(n.id, 'node'); nodeIds.add(n.id); }
    strOk(n.title, `node ${n.id}.title`);
  });

  const items = Array.isArray(pack.items) ? pack.items : [];
  if (!items.length) bad('items: a course needs at least one item');
  const itemIds = new Set(items.filter(isObj).map((it) => it.id));
  const facetIds = new Set(items.filter(isObj).flatMap((it) => (Array.isArray(it.facets) ? it.facets : []).filter(isObj).map((f) => f.id)));
  const refs = new Set();
  items.forEach((it, i) => {
    if (!isObj(it)) return bad(`items[${i}] must be an object`);
    const at = `item ${it.id}`;
    if (idOk(it.id, `items[${i}]`)) claim(it.id, 'item');
    if (!nodeIds.has(it.node)) bad(`${at}: node ${JSON.stringify(it.node)} is not in nodes`);
    if (typeof it.kind !== 'string' || !/^[a-z][a-z0-9_-]{0,39}$/.test(it.kind)) bad(`${at}: kind must be a short lowercase word`);
    strOk(it.title, `${at}.title`);
    if (it.payload != null && !isObj(it.payload)) bad(`${at}: payload must be an object`);
    for (const r of it.requires || []) {
      if (!itemIds.has(r)) bad(`${at}: requires unknown item ${r}`);
      if (r === it.id) bad(`${at}: requires itself`);
    }
    mediaRefs(it.payload, refs);
    const facets = Array.isArray(it.facets) ? it.facets : [];
    if (!facets.length) bad(`${at}: needs at least one facet`);
    facets.forEach((f, j) => {
      if (!isObj(f)) return bad(`${at}.facets[${j}] must be an object`);
      const fat = `facet ${f.id}`;
      if (idOk(f.id, `${at}.facets[${j}]`)) claim(f.id, 'facet');
      strOk(f.name, `${fat}.name`, 80);
      for (const r of f.requires || []) if (!facetIds.has(r) || r === f.id) bad(`${fat}: requires unknown facet ${r}`);
      const exs = Array.isArray(f.exercises) ? f.exercises : [];
      if (!exs.length) bad(`${fat}: needs at least one exercise`);
      exs.forEach((e, k) => {
        if (!isObj(e)) return bad(`${fat}.exercises[${k}] must be an object`);
        if (idOk(e.id, `${fat}.exercises[${k}]`)) claim(e.id, 'exercise');
        for (const m of validateExercise(e)) bad(`exercise ${e.id}: ${m}`);
        mediaRefs(e.prompt, refs);
        mediaRefs(e.answer, refs);
      });
    });
  });
  if (!errs.length) {
    const cycle = findCycle(items);
    if (cycle) bad(`items: prerequisite loop ${cycle.join(' → ')}`);
  }

  const media = Array.isArray(pack.media) ? pack.media : [];
  const listed = new Set();
  media.forEach((m, i) => {
    if (!isObj(m) || !SHA_RE.test(m.sha256 || '')) return bad(`media[${i}]: sha256 must be 64 lowercase hex characters`);
    if (!MIME_RE.test(m.mime || '')) bad(`media ${m.sha256}: mime ${JSON.stringify(m.mime)} is not allowed`);
    if (typeof m.file !== 'string' || m.file.includes('..') || path.isAbsolute(m.file)) bad(`media ${m.sha256}: file must be a path inside the pack`);
    listed.add(m.sha256);
  });
  for (const r of refs) {
    if (!SHA_RE.test(r)) bad(`media reference ${JSON.stringify(r)} is not a sha256`);
    else if (!listed.has(r) && !knownMedia(r)) bad(`media ${r} is referenced but neither in the pack nor already stored`);
  }
  return errs;
}

/** A prerequisite loop would lock every item in it forever. */
function findCycle(items) {
  const req = new Map(items.map((it) => [it.id, it.requires || []]));
  const state = new Map();
  const stack = [];
  const visit = (id) => {
    if (state.get(id) === 2) return null;
    if (state.get(id) === 1) return [...stack.slice(stack.indexOf(id)), id];
    state.set(id, 1); stack.push(id);
    for (const r of req.get(id) || []) { const c = visit(r); if (c) return c; }
    stack.pop(); state.set(id, 2);
    return null;
  };
  for (const id of req.keys()) { const c = visit(id); if (c) return c; }
  return null;
}

/** Ids are global. A pack may not take over a node, item, facet or exercise that
 *  another course owns, or one course's import would silently retire the other's. */
function foreignIds(db, pack) {
  const cid = pack.course.id;
  const out = [];
  const owner = {
    node: db.prepare('SELECT course_id AS c FROM nodes WHERE id = ?'),
    item: db.prepare('SELECT course_id AS c FROM items WHERE id = ?'),
    facet: db.prepare('SELECT i.course_id AS c FROM facets f JOIN items i ON i.id = f.item_id WHERE f.id = ?'),
    exercise: db.prepare(`SELECT i.course_id AS c FROM exercises e JOIN facets f ON f.id = e.facet_id
      JOIN items i ON i.id = f.item_id WHERE e.id = ?`),
  };
  const check = (what, id) => {
    const row = owner[what].get(id);
    if (row && row.c !== cid && out.length < 50) out.push(`${what} ${id} belongs to course ${row.c}`);
  };
  pack.nodes.forEach((n) => check('node', n.id));
  for (const it of pack.items) {
    check('item', it.id);
    for (const f of it.facets) { check('facet', f.id); f.exercises.forEach((e) => check('exercise', e.id)); }
  }
  return out;
}

function mediaPath(mediaDir, sha) { return path.join(mediaDir, sha.slice(0, 2), sha); }

/**
 * Import a validated pack. Media files are read from `packDir`, checked against their
 * declared hash, and stored under `mediaDir` by hash. One transaction: a pack lands
 * whole or not at all (media files written before a failed transaction are harmless,
 * being addressed by their own content).
 */
function importPack(db, pack, { packDir = '.', mediaDir, now = Date.now() } = {}) {
  const existing = db.prepare('SELECT version FROM courses WHERE id = ?').get(pack.course?.id) || null;
  const knownMedia = (sha) => !!db.prepare('SELECT 1 FROM media WHERE sha256 = ?').get(sha);
  const errors = validatePack(pack, { knownMedia, existing });
  if (!errors.length) errors.push(...foreignIds(db, pack));
  if (errors.length) return { ok: false, errors };

  const staged = [];
  for (const m of pack.media || []) {
    if (knownMedia(m.sha256)) continue;
    const src = path.resolve(packDir, m.file);
    if (!src.startsWith(path.resolve(packDir) + path.sep)) return { ok: false, errors: [`media ${m.sha256}: file escapes the pack`] };
    let buf;
    try { buf = fs.readFileSync(src); } catch { return { ok: false, errors: [`media ${m.sha256}: cannot read ${m.file}`] }; }
    if (sha256(buf) !== m.sha256) return { ok: false, errors: [`media ${m.file}: content does not match its sha256`] };
    staged.push({ ...m, buf });
  }
  if (staged.length && !mediaDir) return { ok: false, errors: ['mediaDir is required to store media'] };
  for (const m of staged) {
    const dest = mediaPath(mediaDir, m.sha256);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    if (!fs.existsSync(dest)) fs.writeFileSync(dest, m.buf);
  }

  const J = JSON.stringify;
  const c = pack.course;
  const counts = { nodes: 0, items: 0, facets: 0, exercises: 0, media: staged.length, retired: 0 };
  db.transaction(() => {
    db.prepare(`INSERT INTO subjects (id, title, description, meta, updated_at) VALUES (?, ?, ?, ?, ?)
      ON CONFLICT(id) DO UPDATE SET title=excluded.title, description=excluded.description, meta=excluded.meta, updated_at=excluded.updated_at`)
      .run(pack.subject.id, pack.subject.title, pack.subject.description ?? null, J(pack.subject.meta || {}), now);
    db.prepare(`INSERT INTO courses (id, subject_id, title, description, version, digest, meta, updated_at) VALUES (?, ?, ?, ?, ?, '', ?, ?)
      ON CONFLICT(id) DO UPDATE SET subject_id=excluded.subject_id, title=excluded.title, description=excluded.description,
        version=excluded.version, meta=excluded.meta, updated_at=excluded.updated_at`)
      .run(c.id, pack.subject.id, c.title, c.description ?? null, c.version, J(c.meta || {}), now);

    // retire everything of this course first; the upserts below revive what remains
    const wasActive = [];
    for (const t of ['exercises', 'facets', 'items', 'nodes']) {
      const scope = {
        nodes: 'course_id = ?',
        items: 'course_id = ?',
        facets: 'item_id IN (SELECT id FROM items WHERE course_id = ?)',
        exercises: 'facet_id IN (SELECT f.id FROM facets f JOIN items i ON i.id = f.item_id WHERE i.course_id = ?)',
      }[t];
      for (const r of db.prepare(`SELECT id FROM ${t} WHERE retired = 0 AND ${scope}`).all(c.id)) wasActive.push(r.id);
      db.prepare(`UPDATE ${t} SET retired = 1 WHERE retired = 0 AND ${scope}`).run(c.id);
    }
    db.prepare('DELETE FROM item_requires WHERE item_id IN (SELECT id FROM items WHERE course_id = ?)').run(c.id);
    db.prepare('DELETE FROM sources WHERE course_id = ?').run(c.id);

    const upNode = db.prepare(`INSERT INTO nodes (id, course_id, title, description, position, retired) VALUES (?, ?, ?, ?, ?, 0)
      ON CONFLICT(id) DO UPDATE SET course_id=excluded.course_id, title=excluded.title, description=excluded.description, position=excluded.position, retired=0`);
    const upItem = db.prepare(`INSERT INTO items (id, course_id, node_id, kind, title, payload, position, retired) VALUES (?, ?, ?, ?, ?, ?, ?, 0)
      ON CONFLICT(id) DO UPDATE SET course_id=excluded.course_id, node_id=excluded.node_id, kind=excluded.kind, title=excluded.title,
        payload=excluded.payload, position=excluded.position, retired=0`);
    const upReq = db.prepare('INSERT OR IGNORE INTO item_requires (item_id, requires_id) VALUES (?, ?)');
    const upFacet = db.prepare(`INSERT INTO facets (id, item_id, name, position, requires, retired) VALUES (?, ?, ?, ?, ?, 0)
      ON CONFLICT(id) DO UPDATE SET item_id=excluded.item_id, name=excluded.name, position=excluded.position, requires=excluded.requires, retired=0`);
    const upEx = db.prepare(`INSERT INTO exercises (id, facet_id, kind, prompt, answer, position, retired) VALUES (?, ?, ?, ?, ?, ?, 0)
      ON CONFLICT(id) DO UPDATE SET facet_id=excluded.facet_id, kind=excluded.kind, prompt=excluded.prompt, answer=excluded.answer,
        position=excluded.position, retired=0`);
    const upMedia = db.prepare('INSERT OR IGNORE INTO media (sha256, mime, bytes, created_at) VALUES (?, ?, ?, ?)');
    const upSource = db.prepare('INSERT INTO sources (course_id, id, title, url, license, attribution) VALUES (?, ?, ?, ?, ?, ?)');

    pack.nodes.forEach((n, i) => { upNode.run(n.id, c.id, n.title, n.description ?? null, i); counts.nodes++; });
    pack.items.forEach((it, i) => {
      upItem.run(it.id, c.id, it.node, it.kind, it.title, J(it.payload || {}), i);
      counts.items++;
      it.facets.forEach((f, j) => {
        upFacet.run(f.id, it.id, f.name, j, J(f.requires || []));
        counts.facets++;
        f.exercises.forEach((e, k) => {
          upEx.run(e.id, f.id, e.kind, J(e.prompt || {}), J(e.answer), k);
          counts.exercises++;
        });
      });
    });
    pack.items.forEach((it) => (it.requires || []).forEach((r) => upReq.run(it.id, r)));
    for (const m of staged) upMedia.run(m.sha256, m.mime, m.buf.length, now);
    for (const s of pack.sources) upSource.run(c.id, s.id, s.title, s.url ?? null, s.license, s.attribution ?? null);
    const kept = new Set([...pack.nodes.map((n) => n.id), ...pack.items.flatMap((it) =>
      [it.id, ...it.facets.flatMap((f) => [f.id, ...f.exercises.map((e) => e.id)])])]);
    counts.retired = wasActive.filter((id) => !kept.has(id)).length;
    const digest = sha256(Buffer.from(JSON.stringify(exportCourse(db, c.id, { withDigest: false }))));
    db.prepare('UPDATE courses SET digest = ? WHERE id = ?').run(digest, c.id);
  })();
  return { ok: true, course: c.id, version: c.version, counts };
}

/**
 * The course as a client needs it offline: the same shape as a pack, positions
 * implied by order, retired rows left out. This is what Tonearm downloads and hands
 * to the watch, and what the watch's engine runs on.
 */
function exportCourse(db, courseId, { withDigest = true } = {}) {
  const course = db.prepare('SELECT * FROM courses WHERE id = ?').get(courseId);
  if (!course) return null;
  const P = (s) => JSON.parse(s);
  const subject = db.prepare('SELECT id, title, description FROM subjects WHERE id = ?').get(course.subject_id);
  const nodes = db.prepare('SELECT id, title, description FROM nodes WHERE course_id = ? AND retired = 0 ORDER BY position').all(courseId);
  const items = db.prepare('SELECT id, node_id, kind, title, payload FROM items WHERE course_id = ? AND retired = 0 ORDER BY position').all(courseId);
  const reqs = db.prepare(`SELECT r.item_id, r.requires_id FROM item_requires r JOIN items i ON i.id = r.item_id
    WHERE i.course_id = ? ORDER BY r.item_id, r.requires_id`).all(courseId);
  const facets = db.prepare(`SELECT f.id, f.item_id, f.name, f.requires FROM facets f JOIN items i ON i.id = f.item_id
    WHERE i.course_id = ? AND f.retired = 0 ORDER BY i.position, f.position`).all(courseId);
  const exercises = db.prepare(`SELECT e.id, e.facet_id, e.kind, e.prompt, e.answer FROM exercises e
    JOIN facets f ON f.id = e.facet_id JOIN items i ON i.id = f.item_id
    WHERE i.course_id = ? AND e.retired = 0 AND f.retired = 0 ORDER BY i.position, f.position, e.position`).all(courseId);
  const sources = db.prepare('SELECT id, title, url, license, attribution FROM sources WHERE course_id = ? ORDER BY id').all(courseId);

  const reqBy = new Map();
  for (const r of reqs) { if (!reqBy.has(r.item_id)) reqBy.set(r.item_id, []); reqBy.get(r.item_id).push(r.requires_id); }
  const exBy = new Map();
  for (const e of exercises) {
    if (!exBy.has(e.facet_id)) exBy.set(e.facet_id, []);
    exBy.get(e.facet_id).push(clean({ id: e.id, kind: e.kind, prompt: P(e.prompt), answer: P(e.answer) }));
  }
  const fBy = new Map();
  for (const f of facets) {
    if (!fBy.has(f.item_id)) fBy.set(f.item_id, []);
    fBy.get(f.item_id).push(clean({ id: f.id, name: f.name, requires: P(f.requires), exercises: exBy.get(f.id) || [] }));
  }
  const refs = new Set();
  const out = {
    format: FORMAT,
    subject: clean(subject),
    course: clean({ id: course.id, title: course.title, description: course.description, version: course.version }),
    sources: sources.map(clean),
    nodes: nodes.map(clean),
    items: items.map((it) => {
      const row = clean({ id: it.id, node: it.node_id, kind: it.kind, title: it.title, payload: P(it.payload),
        requires: reqBy.get(it.id) || [], facets: fBy.get(it.id) || [] });
      mediaRefs(row, refs);
      return row;
    }),
  };
  const sorted = [...refs].sort();
  const mediaRows = sorted.length
    ? db.prepare(`SELECT sha256, mime, bytes FROM media WHERE sha256 IN (${sorted.map(() => '?').join(',')}) ORDER BY sha256`).all(...sorted)
    : [];
  out.media = mediaRows;
  if (withDigest) out.digest = course.digest;
  return out;
}

/** Drop null/empty-list fields so the export stays small and its digest stable. */
function clean(o) {
  const r = {};
  for (const [k, v] of Object.entries(o)) {
    if (v == null) continue;
    if (Array.isArray(v) && !v.length && k !== 'facets' && k !== 'exercises') continue;
    if (isObj(v) && !Object.keys(v).length && k !== 'answer') continue;
    r[k] = v;
  }
  return r;
}

module.exports = { FORMAT, validatePack, importPack, exportCourse, mediaRefs, mediaPath, findCycle, sha256 };
