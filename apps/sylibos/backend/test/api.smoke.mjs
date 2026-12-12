// api.smoke.mjs — SylibOS over HTTP, against the real server.
//
// Three courses from three subjects go in: AML and calculus (the sample packs, by the
// admin import route) and a one-item course with an audio file (by the import script,
// which is how media arrive). Two learners, with forged RS256 tokens, prove that state
// is per person. Asserts:
//   · packs: admin-only import, a bad pack is refused with the reason, a re-import
//     retires what the new version dropped, an older version is refused
//   · the offline pack and its ETag (304 until the content changes), media by hash
//   · a lesson: only kinds the device can show, no answers leaked for server-checked kinds
//   · answers: graded on the server where it can (multiple choice, number, formula),
//     the device's score where it cannot, idempotent by id, late answers replayed
//   · scoping: B never sees A's state; the write scope is enforced
//   · settings validate; every declared dataset answers what it declares
//
//   node apps/sylibos/backend/test/api.smoke.mjs
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { createHash, randomUUID } from 'node:crypto';
import { createRequire } from 'node:module';
import { smoke, forgeTokens, checkDeclaredDatasets } from '../../../../test/lib/smoke.mjs';

const require = createRequire(import.meta.url);
const { DATASETS } = require('../discovery.js');
const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND = join(__dirname, '..');
const SAMPLES = join(BACKEND, '..', 'packs', 'samples');

// Claimed in the suite-manifest port registry ('sylibos:api.smoke').
const PORT = 3995;
const BASE = `http://127.0.0.1:${PORT}`;
const ISSUER = 'jkos-auth';

const { tmp, ok, boot, crashed, done } = smoke('sylibos.api.smoke');
const DB_PATH = join(tmp, 'sylibos.db');
const MEDIA_DIR = join(tmp, 'media');

const { publicKey, mkToken } = forgeTokens({ issuer: ISSUER });
const ADMIN = mkToken({ sub: 801, role: 'admin', scope: ['sylibos:write'] });
const A = mkToken({ sub: 802, role: 'user', scope: ['sylibos:write'] });
const B = mkToken({ sub: 803, role: 'user', scope: ['sylibos:write'] });
const READONLY = mkToken({ sub: 804, role: 'user', scope: ['beigeboard:write'] });

async function req(method, path, body, token, headers = {}) {
  const h = { ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  if (token) h.Authorization = `Bearer ${token}`;
  const r = await fetch(BASE + path, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const buf = Buffer.from(await r.arrayBuffer());
  let json = null; try { json = JSON.parse(buf.toString('utf8')); } catch { /* binary or empty */ }
  return { status: r.status, json, buf, headers: r.headers };
}

/* A one-item course with an audio file, imported by the script before boot. */
const AUDIO = Buffer.from('ID3 fake audio bytes for the smoke');
const AUDIO_SHA = createHash('sha256').update(AUDIO).digest('hex');
const mediaPackDir = join(tmp, 'pack-zh');
mkdirSync(join(mediaPackDir, 'media'), { recursive: true });
writeFileSync(join(mediaPackDir, 'media', 'ni3.mp3'), AUDIO);
const zhPack = {
  format: 'sylibos.pack/1',
  subject: { id: 'zh', title: 'Mandarin' },
  course: { id: 'zh.smoke', title: 'Smoke Mandarin', version: 1 },
  sources: [{ id: 'test', title: 'Test', license: 'CC0-1.0' }],
  nodes: [{ id: 'zh.smoke.n1', title: 'Greetings' }],
  items: [{
    id: 'zh.smoke.ni', node: 'zh.smoke.n1', kind: 'hanzi', title: '你', payload: { pinyin: 'nǐ', media: AUDIO_SHA },
    facets: [
      { id: 'zh.smoke.ni.meaning', name: 'meaning', exercises: [
        { id: 'zh.smoke.ni.meaning.mcq', kind: 'mcq', prompt: { text: '你' }, answer: { choices: ['you', 'good', 'person'], correct: 0 } },
        { id: 'zh.smoke.ni.meaning.listen', kind: 'mcq', prompt: { media: AUDIO_SHA }, answer: { choices: ['你', '好'], correct: 0 } }] },
      { id: 'zh.smoke.ni.writing', name: 'writing', requires: ['zh.smoke.ni.meaning'], exercises: [
        { id: 'zh.smoke.ni.writing.ink', kind: 'ink', prompt: { text: 'Write "you"' }, answer: { target: '你' } }] },
    ],
  }],
  media: [{ sha256: AUDIO_SHA, mime: 'audio/mpeg', file: 'media/ni3.mp3' }],
};
writeFileSync(join(mediaPackDir, 'pack.json'), JSON.stringify(zhPack));

try {
  const imp = execFileSync(process.execPath, [join(BACKEND, 'scripts', 'import-pack.js'), join(mediaPackDir, 'pack.json'), '--db', DB_PATH, '--media', MEDIA_DIR], { encoding: 'utf8' });
  ok(/imported zh\.smoke v1/.test(imp), `the import script loads a pack with media (${imp.trim()})`);

  await boot({ cwd: BACKEND, port: PORT, service: 'sylibos', env: {
    DB_PATH, MEDIA_DIR, JKOS_AUTH_PUBLIC_KEY: publicKey, JKOS_AUTH_ISSUER: ISSUER,
  } });

  /* ── packs ─────────────────────────────────────────────────────────────── */
  const aml = JSON.parse(readFileSync(join(SAMPLES, 'aml-basics.pack.json'), 'utf8'));
  const calc = JSON.parse(readFileSync(join(SAMPLES, 'calculus-derivatives.pack.json'), 'utf8'));
  ok((await req('POST', '/api/packs', { pack: aml }, A)).status === 403, 'a non-admin cannot import a course');
  const broken = structuredClone(calc);
  broken.items[0].facets[0].exercises[0].kind = 'telepathy';
  const br = await req('POST', '/api/packs', { pack: broken }, ADMIN);
  ok(br.status === 422 && /unknown exercise kind 'telepathy'/.test(br.json?.error), `a bad pack is refused with the reason (${br.json?.error})`);
  const r1 = await req('POST', '/api/packs', { pack: aml }, ADMIN);
  const r2 = await req('POST', '/api/packs', { pack: calc }, ADMIN);
  ok(r1.status === 201 && r1.json.counts.items === 8, `AML imports (${JSON.stringify(r1.json)})`);
  ok(r2.status === 201 && r2.json.counts.items === 4, `calculus imports (${JSON.stringify(r2.json)})`);

  const courses = (await req('GET', '/api/courses', undefined, A)).json;
  ok(Array.isArray(courses) && ['aml.basics', 'calculus.derivatives', 'zh.smoke'].every((id) => courses.some((c) => c.id === id)),
    `three subjects, one list (got ${courses?.map((c) => c.id)})`);

  /* ── offline pack and media ────────────────────────────────────────────── */
  const pk = await req('GET', '/api/courses/zh.smoke/pack', undefined, A);
  ok(pk.status === 200 && pk.json.items[0].facets.length === 2 && pk.json.media[0].sha256 === AUDIO_SHA, 'the offline pack carries items, facets and media');
  const etag = pk.headers.get('etag');
  ok(etag === `"${pk.json.digest}"`, 'the pack ETag is its digest');
  ok((await req('GET', '/api/courses/zh.smoke/pack', undefined, A, { 'If-None-Match': etag })).status === 304, 'an unchanged pack answers 304');
  const media = await req('GET', `/api/media/${AUDIO_SHA}`, undefined, A);
  ok(media.status === 200 && media.headers.get('content-type') === 'audio/mpeg' && media.buf.equals(AUDIO), 'media come back byte for byte with their type');
  ok((await req('GET', `/api/media/${'0'.repeat(64)}`, undefined, A)).status === 404, 'unknown media are 404');

  /* ── a lesson ──────────────────────────────────────────────────────────── */
  ok((await req('POST', '/api/enrollments', { course: 'nope' }, A)).status === 404, 'enrolling in a missing course is 404');
  ok((await req('POST', '/api/enrollments', { course: 'aml.basics' }, A)).status === 201, 'A enrolls in AML');
  const lesson = (await req('GET', '/api/courses/aml.basics/lesson?kinds=mcq,flash', undefined, A)).json;
  ok(lesson.cards.length > 0 && lesson.cards.every((c) => ['mcq', 'flash'].includes(c.kind)), 'a lesson holds only kinds the device shows');
  ok(lesson.cards.every((c) => c.reason === 'new'), 'a first lesson is all new');
  ok(!lesson.cards.some((c) => c.facet === 'aml.stages.order.seq'), 'an item waits for its prerequisites');
  const mcqCard = lesson.cards.find((c) => c.kind === 'mcq');
  ok(mcqCard && !('answer' in mcqCard) && Array.isArray(mcqCard.choices), 'a server-checked card shows its choices, not its answer');
  ok((await req('GET', '/api/courses/aml.basics/lesson?kinds=telepathy', undefined, A)).status === 400, 'an unknown kind in the query is a 400');

  /* ── answers ───────────────────────────────────────────────────────────── */
  const t0 = Date.now() - 60000;
  const place = (id, choice, i) => ({ id, facet: 'aml.stage.placement.def', exercise: 'aml.stage.placement.def.mcq1', at: t0 + i * 1000, response: { choice }, device: 'watch-1' });
  const first = await req('POST', '/api/reviews', { reviews: [place('u1', 2, 0)] }, A);
  ok(first.status === 201 && first.json.results[0].correct === false && first.json.results[0].grade === 1, 'a wrong choice is graded wrong by the server');
  const lie = await req('POST', '/api/reviews', { reviews: [{ ...place('u2', 2, 1), grade: 4 }] }, A);
  ok(lie.json.results[0].correct === false, 'a device cannot overrule the server on a kind the server checks');
  const u3 = place('u3', 0, 2);
  const u4 = { id: 'u4', facet: 'aml.stage.placement.def', exercise: 'aml.stage.placement.def.typed', at: t0 + 3000, response: { text: ' Placement ' } };
  const grad = await req('POST', '/api/reviews', { reviews: [u3, u4] }, A);
  ok(grad.json.states['aml.stage.placement.def']?.state === 'review', `two variants right graduates the facet (${JSON.stringify(grad.json.states)})`);
  const dup = await req('POST', '/api/reviews', { reviews: [u3] }, A);
  ok(dup.status === 201 && dup.json.results[0].duplicate === true && !Object.keys(dup.json.states).length, 'a resent answer is a duplicate and changes nothing');
  const flash = await req('POST', '/api/reviews', { reviews: [{ id: randomUUID(), facet: 'aml.structuring.def', exercise: 'aml.structuring.def.flash', at: t0 + 4000, grade: 3 }] }, A);
  ok(flash.json.results[0].grade === 3, 'a self-graded flashcard keeps the learner\'s grade');
  const ink = await req('POST', '/api/reviews', { reviews: [{ id: randomUUID(), facet: 'zh.smoke.ni.writing', exercise: 'zh.smoke.ni.writing.ink', at: t0 + 5000, score: 0.7 }] }, A);
  ok(ink.json.results[0].grade === 2 && ink.json.results[0].correct === true, 'a device score of 0.7 is a Hard pass');
  const noResp = await req('POST', '/api/reviews', { reviews: [{ id: 'x1', facet: 'aml.ctr.threshold', exercise: 'aml.ctr.threshold.num', at: t0 }] }, A);
  ok(noResp.status === 400, 'a server-checked answer without its response is refused');
  const num = await req('POST', '/api/reviews', { reviews: [{ id: 'n1', facet: 'aml.ctr.threshold', exercise: 'aml.ctr.threshold.num', at: t0 + 6000, response: { value: '10,000' } }] }, A);
  ok(num.json.results[0].correct === true, 'a number is checked on the server');
  ok((await req('POST', '/api/reviews', { reviews: [{ id: 'f1', facet: 'aml.ctr.threshold', at: Date.now() + 3600000, correct: true }] }, A)).status === 400, 'an answer from the future is refused');
  ok((await req('POST', '/api/reviews', { reviews: [{ id: 'f2', facet: 'aml.ctr.threshold', exercise: 'calc.d.sin.apply.mcq', at: t0, correct: true }] }, A)).status === 400, 'an exercise must belong to the facet');

  /* late answer: arrives after a newer one, so the facet is replayed from the log */
  await req('POST', '/api/enrollments', { course: 'calculus.derivatives' }, A);
  const sinF = 'calc.d.sin.apply';
  await req('POST', '/api/reviews', { reviews: [{ id: 's2', facet: sinF, exercise: 'calc.d.sin.apply.mcq', at: t0 + 20000, response: { choice: 0 } }] }, A);
  const late = await req('POST', '/api/reviews', { reviews: [{ id: 's1', facet: sinF, exercise: 'calc.d.sin.apply.expr', at: t0 + 10000, response: { text: 'cos(x)' } }] }, A);
  const sinState = late.json.states[sinF];
  ok(sinState?.state === 'review' && sinState.lastReviewAt === t0 + 20000, `a late answer is replayed in time order (${JSON.stringify(sinState)})`);
  const exprWrong = await req('POST', '/api/reviews', { reviews: [{ id: 'p1', facet: 'calc.d.power.apply', exercise: 'calc.d.power.apply.x3', at: t0 + 30000, response: { text: '3x' } }] }, A);
  ok(exprWrong.json.results[0].correct === false, 'a wrong formula is caught');

  /* ── scoping ───────────────────────────────────────────────────────────── */
  const stA = (await req('GET', '/api/courses/aml.basics/state', undefined, A)).json;
  const stB = (await req('GET', '/api/courses/aml.basics/state', undefined, B)).json;
  ok(stA.length >= 2 && stB.length === 0, `state is per learner (A ${stA.length}, B ${stB.length})`);
  const since = Math.max(...stA.map((s) => s.updatedAt));
  ok((await req('GET', `/api/courses/aml.basics/state?since=${since}`, undefined, A)).json.length === 0, 'state since the newest row is empty (the sync cursor works)');
  ok((await req('POST', '/api/reviews', { reviews: [place('ro', 0, 9)] }, READONLY)).status === 403, 'without sylibos:write an answer is refused');
  const listB = (await req('GET', '/api/courses', undefined, B)).json;
  ok(listB.every((c) => !c.enrolled && c.progress === null), 'B sees the catalogue, none of A\'s progress');

  /* ── re-import: a newer version retires what it dropped; an older one is refused ── */
  const calc2 = structuredClone(calc);
  calc2.course.version = 2;
  calc2.items = calc2.items.filter((it) => it.id !== 'calc.d.exp');
  const re = await req('POST', '/api/packs', { pack: calc2 }, ADMIN);
  ok(re.status === 201 && re.json.counts.retired === 4, `v2 retires the dropped item, its facet and both exercises (${JSON.stringify(re.json?.counts)})`);
  const pk2 = await req('GET', '/api/courses/calculus.derivatives/pack', undefined, A);
  ok(!pk2.json.items.some((it) => it.id === 'calc.d.exp'), 'a retired item leaves the offline pack');
  ok((await req('POST', '/api/packs', { pack: calc }, ADMIN)).status === 422, 'an older version than the imported one is refused');
  const steal = structuredClone(aml);
  steal.course = { id: 'aml.copy', title: 'Copy', version: 1 };
  ok((await req('POST', '/api/packs', { pack: steal }, ADMIN)).status === 422, 'a pack cannot take over another course\'s ids');

  /* ── settings and devices ──────────────────────────────────────────────── */
  ok((await req('PATCH', '/api/settings', { newPerDay: -1 }, A)).status === 400, 'a negative daily limit is refused');
  ok((await req('PATCH', '/api/settings', { nudges: { windows: [{ start: '22:00', end: '07:00' }] } }, A)).status === 400, 'a nudge window must start before it ends');
  const set = await req('PATCH', '/api/settings', { newPerDay: 0, timeZone: 'America/Chicago', nudges: { perDay: 3 } }, A);
  ok(set.status === 200 && set.json.nudges.perDay === 3 && set.json.nudges.minGapMinutes === 90, 'settings merge and keep defaults');
  const none = (await req('GET', '/api/courses/aml.basics/lesson', undefined, A)).json;
  ok(none.cards.every((c) => c.reason !== 'new'), 'with newPerDay 0 a lesson offers nothing new');
  ok((await req('POST', '/api/devices', { id: 'watch-1', name: 'Galaxy Watch 9', kinds: ['mcq', 'ink', 'speech', 'tone', 'flash'] }, A)).status === 201, 'a watch registers its kinds');
  ok((await req('POST', '/api/devices', { id: 'w2', kinds: ['telepathy'] }, A)).status === 400, 'a device cannot claim an unknown kind');

  /* ── every declared dataset answers what it declares ───────────────────── */
  await checkDeclaredDatasets({
    ok, doc: DATASETS, base: `${BASE}/api`,
    params: { id: 'aml.basics' },
    skip: { media: 'binary, checked byte for byte above' },
    fetchOpts: { headers: { Authorization: `Bearer ${A}` } },
  });
} catch (e) { crashed(e); } finally { done(); }
