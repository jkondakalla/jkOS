// lazuros.smoke.mjs — boots the real server in front of a stand-in for Ollama (and for the
// gate in front of it), with real RS256 tokens for two people and a guest.
//
// What must hold: a question becomes a job and the job its answer; nobody reads, deletes or
// is slowed by anyone else's; the text of a question is gone once it is answered; a repeated
// request runs once; a PC that is in use or gone makes a question wait, not fail; a finished job and
// a job's owner cannot be changed even by a direct write to the database.
//
//   node apps/lazuros/backend/test/lazuros.smoke.mjs
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { smoke, forgeTokens, startServer, checkDeclaredDatasets } from '../../../../test/lib/smoke.mjs';

const BACKEND = join(dirname(fileURLToPath(import.meta.url)), '..');
const require = createRequire(join(BACKEND, 'package.json'));
const Database = require('better-sqlite3');
const { DATASETS, LIMITS } = require('./docs.js');
const { cleanDate, cleanTime, cleanItems } = require('./src/tasks.js');
const { calendar } = require('./src/run.js');
const { checkActivityDoc } = require('@jkos/weave/activity');
const { validateWidget } = require('@jkos/widgets');

const PORT = 3995;
const BASE = `http://127.0.0.1:${PORT}`;
const { tmp, ok, boot, crashed, done } = smoke('lazuros.smoke');
const DB_PATH = join(tmp, 'lazuros.db');

const { publicKey, mkToken } = forgeTokens();
const scope = ['lazuros:read', 'lazuros:write'];
const aud = ['lazuros'];
const A = mkToken({ sub: 1, role: 'admin', scope, aud });
const B = mkToken({ sub: 2, role: 'user', scope, aud });
const C = mkToken({ sub: 3, role: 'user', scope, aud });
const GUEST = mkToken({ sub: 9, role: 'guest', scope, aud });
const ELSEWHERE = mkToken({ sub: 1, role: 'admin', scope, aud: ['kouros'] });

// ── The stand-in: `pc.away` is 'busy' (the gate says so) or 'gone' (nothing answers), `pc.answer` decides what the model says ──
const pc = { away: null, chats: [], versions: 0, answer: () => 'ok', hold: null, cut: false, refuse: 0 };
const fake = createServer((req, res) => {
  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', async () => {
    const send = (status, body, headers = {}) => { res.writeHead(status, { 'Content-Type': 'application/json', ...headers }); res.end(JSON.stringify(body)); };
    if (req.headers['x-lazuros']) pc.line = JSON.parse(req.headers['x-lazuros']);
    if (req.url === '/api/version') { pc.versions++; if (pc.away === 'gone') return req.socket.destroy(); return pc.away ? send(503, { error: 'in use' }, { 'X-Emily': 'busy' }) : send(200, { version: '1' }); }
    if (req.url !== '/api/chat') return send(404, { error: 'no' });
    const body = JSON.parse(Buffer.concat(chunks));
    pc.chats.push(body);
    if (pc.refuse > 0) { pc.refuse--; return send(503, { error: 'in use' }, { 'X-Emily': 'busy' }); }
    if (pc.cut) { if (pc.cut === 'once') pc.cut = false; return req.socket.destroy(); }
    if (pc.hold) await pc.hold;
    const a = pc.answer(body);
    if (a?.status) return send(a.status, { error: a.error });
    if (a?.calls) return send(200, { message: { role: 'assistant', content: '', tool_calls: a.calls }, done: true, done_reason: 'stop' });
    send(200, { message: { role: 'assistant', content: typeof a === 'string' ? a : JSON.stringify(a) }, done: true, done_reason: 'stop' });
  });
});
await new Promise((r) => fake.listen(0, '127.0.0.1', r));
fake.unref();
const env = {
  DB_PATH, JKOS_APP_ID: 'lazuros', JKOS_AUTH_PUBLIC_KEY: publicKey, JKOS_AUTH_ISSUER: 'jkos-auth',
  OLLAMA_URL: `http://127.0.0.1:${fake.address().port}`,
  LAZUROS_MODEL: 'plain', LAZUROS_UNCENSORED_MODEL: 'free', LAZUROS_RETRY_MS: '150',
};

async function req(method, path, token, body, headers = {}) {
  const r = await fetch(BASE + path, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...headers },
    body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
  });
  return { status: r.status, headers: r.headers, json: await r.json().catch(() => null) };
}
const job = async (id, token) => (await req('GET', `/api/jobs?job_id=${id}`, token)).json?.[0];
async function until(id, token, test = (j) => j?.status === 'DONE' || j?.status === 'FAILED', ms = 8000) {
  for (const end = Date.now() + ms; Date.now() < end; await new Promise((r) => setTimeout(r, 40))) {
    const j = await job(id, token);
    if (test(j)) return j;
  }
  return job(id, token);
}
const ask = async (path, body, token = A, headers) => {
  const r = await req('POST', path, token, body, headers);
  return r.json?.job_id ? until(r.json.job_id, token) : r;
};
const lastChat = () => pc.chats.at(-1);

try {
  await boot({ cwd: BACKEND, port: PORT, service: 'lazuros', env });

  // ── Who gets in ────────────────────────────────────────────────────────────
  ok((await req('GET', '/api/jobs')).status === 401, 'reading jobs needs a session');
  ok((await req('POST', '/api/query', undefined, { text: 'x' })).status === 401, 'asking needs a session');
  ok((await req('POST', '/api/query', GUEST, { text: 'x' })).status === 403, 'a guest cannot ask');
  ok((await req('GET', '/api/jobs', ELSEWHERE)).status === 401, "a token minted for another app is refused (AC-5)");
  ok((await req('GET', '/api/capabilities')).status === 200, 'the declaration is public');
  ok(pc.chats.length === 0, 'no refused request reached the model');

  // ── A question and its answer ──────────────────────────────────────────────
  pc.answer = () => 'Because one person should not be able to do and hide it.';
  const first = await req('POST', '/api/query', A, { text: 'Why segregate duties?' });
  ok(first.status === 202 && typeof first.json?.job_id === 'string', `asking answers 202 with a job (got ${first.status})`);
  const answered = await until(first.json.job_id, A);
  ok(answered?.status === 'DONE' && /do and hide/.test(answered.result?.response), `the job holds the answer (got ${JSON.stringify(answered)})`);
  ok(lastChat().model === 'plain' && lastChat().messages[1].content === 'Why segregate duties?', 'the standard model got the question');

  // ── Only your own ──────────────────────────────────────────────────────────
  const id = first.json.job_id;
  ok((await req('GET', '/api/jobs', B)).json?.length === 0, "B's list does not hold A's job");
  ok((await req('GET', `/api/jobs?job_id=${id}`, B)).json?.length === 0, "B cannot look A's job up by its id");
  ok((await req('DELETE', `/api/jobs/${id}`, B)).status === 404, "B deleting A's job answers 404");
  ok((await job(id, A))?.id === id, "…and A's job is still there");

  // ── The question is forgotten; the database keeps the ends final ───────────
  const db = new Database(DB_PATH);
  ok(db.prepare('SELECT payload FROM jobs WHERE id = ?').get(id).payload === null, 'the question is not kept once it is answered');
  const refuses = (sql) => { try { db.prepare(sql).run(id); return false; } catch { return true; } };
  ok(refuses("UPDATE jobs SET user_id = '2' WHERE id = ?"), 'the database refuses to move a job to another person');
  ok(refuses("UPDATE jobs SET result = '{}' WHERE id = ?"), 'the database refuses to rewrite a finished answer');
  ok(refuses("UPDATE jobs SET status = 'PENDING' WHERE id = ?"), 'the database refuses to reopen a finished job');

  // ── The uncensored model is a role's, not everyone's ───────────────────────
  pc.answer = () => 'fine';
  await ask('/api/query', { text: 'q', model: 'uncensored' });
  ok(lastChat().model === 'free', 'an admin asking for the uncensored model gets it');
  const before = pc.chats.length;
  ok((await req('POST', '/api/query', B, { text: 'q', model: 'uncensored' })).status === 403, 'a plain user asking for it is refused');
  ok((await req('POST', '/api/query', A, { text: 'q', model: 'gpt' })).status === 400, 'an unknown model is refused');
  ok(pc.chats.length === before, '…and neither reached a model');

  // ── Tasks: checked, dated, importable once ─────────────────────────────────
  pc.answer = () => ({ items: [
    { title: '  Call   the dentist ', notes: null, due_date: '2027-01-02', scheduled_time: '3pm' },
    { title: 'Buy milk', notes: '', due_date: '2027-02-31', scheduled_time: '25:00' },
    { title: '', notes: 'no title', due_date: null, scheduled_time: null },
  ] });
  const tasks = await ask('/api/parse-task', { text: 'dentist tomorrow 3pm, milk' }, A, { 'X-JKOS-TZ': 'Pacific/Kiritimati' });
  ok(JSON.stringify(tasks.result?.items) === JSON.stringify([{ title: 'Call the dentist', due_date: '2027-01-02', scheduled_time: '15:00' }, { title: 'Buy milk' }]),
    `a bad date or time is dropped and its task kept (got ${JSON.stringify(tasks.result ?? tasks)})`);
  ok(tasks.result?.import_key === `lazuros:${tasks.id}`, 'the result carries the key that lets it be imported only once');
  const far = new Intl.DateTimeFormat('en-CA', { timeZone: 'Pacific/Kiritimati' }).format(new Date());
  ok(lastChat().messages[0].content.includes(`today, `) && lastChat().messages[0].content.includes(far), "'tomorrow' is read in the asker's own time zone");
  ok(lastChat().format?.properties?.items, 'the model is held to the shape');

  pc.answer = () => ({ items: [] });
  const none = await ask('/api/parse-document', { content: 'The sky was blue.' });
  ok(none.status === 'DONE' && none.result.items.length === 0, 'a document with no tasks is an answer, not a failure');

  pc.answer = () => ({ title: 'Pass the CISA', notes: null, due_date: '2027-06-01', milestones: [{ title: 'Study', due_date: null, tasks: [{ title: 'Buy the manual', due_date: null }] }] });
  const goal = await ask('/api/breakdown-goal', { goal_text: 'pass the CISA by June' });
  ok(goal.result?.items?.[0]?.children?.[0]?.children?.[0]?.title === 'Buy the manual', `a goal nests its milestones and their tasks (got ${JSON.stringify(goal.result ?? goal)})`);

  // ── A drafted widget passes the publish check, and binds only what it was given ──
  const datasets = [{ app: 'beigeboard', dataset: 'items', label: 'Tasks & events', fields: [{ name: 'title', type: 'string' }, { name: 'due_date', type: 'date' }, { name: 'tags', type: 'json' }] }];
  pc.answer = (b) => (b.format.properties.source ? { source: 'beigeboard.items', layout: 'list', label: 'Due soon', empty: 'Nothing due.' } : { title: 'title', detail: 'due_date', sub: 'none' });
  const draft = await ask('/api/widget-generate', { description: 'what is due', datasets });
  ok(draft.result?.spec && validateWidget(draft.result.spec, { published: true }).length === 0, `the draft would pass jkAuth's publish check (got ${JSON.stringify(draft.result ?? draft).slice(0, 200)})`);
  ok(!JSON.stringify(lastChat().format).includes('tags'), 'a structured field is not offered as a line of text');
  ok((await req('POST', '/api/widget-generate', A, { description: 'x', datasets: [{ app: '../x', dataset: 'y', fields: [] }] })).status === 400, 'a malformed data list is refused');

  // ── One step of the assistant: what it wants comes back; nothing is carried out ──
  const TOOLS = [{ type: 'function', function: { name: 'read', parameters: { type: 'object', properties: {} } } }];
  pc.answer = () => ({ calls: [{ function: { name: 'read', arguments: { app: 'beigeboard' } } }] });
  const step = await ask('/api/converse', { messages: [{ role: 'user', content: 'what is due' }], tools: TOOLS });
  ok(step.result?.tool_calls?.[0]?.name === 'read' && step.result.tool_calls[0].arguments.app === 'beigeboard', `a step answers with the call it wants (got ${JSON.stringify(step.result ?? step)})`);
  ok(lastChat().tools.length === 1 && lastChat().messages.length === 1, 'the conversation and the tools reach the model as they were sent');
  ok((await req('POST', '/api/converse', A, { messages: [{ role: 'root', content: 'x' }], tools: TOOLS })).status === 400, 'an unknown role is refused');
  ok((await req('POST', '/api/converse', A, { messages: [{ role: 'user', content: 'x'.repeat(LIMITS.converse) }], tools: TOOLS })).status === 400, 'a conversation over the limit is refused');

  // ── A news report: held against its sources, never taken on trust ──────────
  const SOURCES = '[1] AP: Bridge closes\nThe harbor bridge closed on Monday after inspectors found 14 cracks. "We found damage we could not leave open," said Mayor Ana Ruiz.\n\n[2] Reuters: Harbor bridge shut\nThe harbor bridge will stay closed for 6 weeks while engineers repair the steel, officials said.';
  pc.answer = () => ({
    summary: 'The harbor bridge is closed after inspectors found 14 cracks. Some 900 drivers are stranded.',
    points: [{ text: 'Engineers will repair the steel over 6 weeks. [2]', sources: [2, 9] }, { text: 'Mayor Ana Ruiz said inspectors found damage.', sources: [1, 2] },
      { text: 'Repairs to the harbor bridge cost 80 million.', sources: [1] }, { text: 'Nobody can say where this came from.', sources: [] }],
    quotes: [{ words: 'We found damage we could not leave open', speaker: 'Mayor Ana Ruiz', source: 2 }, { words: 'We found damage we could not leave open', speaker: 'Governor Lee', source: 1 },
      { words: 'This bridge was always a disaster', speaker: 'Mayor Ana Ruiz', source: 1 }],
    differ: 'None', unclear: 'Who pays for the repairs is not known.' });
  const rep = (await ask('/api/write-report', { content: SOURCES })).result;
  ok(rep?.summary === 'The harbor bridge is closed after inspectors found 14 cracks.', `a sentence with a figure no source gives is dropped (got ${rep?.summary})`);
  ok(JSON.stringify(rep?.points) === JSON.stringify([{ text: 'Engineers will repair the steel over 6 weeks.', refs: [2] }, { text: 'Mayor Ana Ruiz said inspectors found damage.', refs: [1] }]), `a point keeps only sources that say it, and goes without one (got ${JSON.stringify(rep?.points)})`);
  ok(rep?.quotes.length === 1 && rep.quotes[0].who === 'Mayor Ana Ruiz' && rep.quotes[0].ref === 1, `a quote is word for word, beside its speaker, under the source that has it (got ${JSON.stringify(rep?.quotes)})`);
  ok(rep?.differ === '' && rep.unclear.startsWith('Who pays'), '"None" is not a disagreement');
  ok((await req('POST', '/api/write-report', A, { content: 'x'.repeat(LIMITS['write-report'] + 1) })).status === 400, 'too many sources are refused');

  // ── Failures say what happened, and an unreadable answer gets one more try ──
  let n = 0;
  pc.answer = () => (n++ ? { items: [{ title: 'ok' }] } : 'not json');
  ok((await ask('/api/parse-task', { text: 'x' })).status === 'DONE' && n === 2, 'an unreadable answer is asked for once more');
  n = 0; pc.answer = () => { n++; return 'never json'; };
  const bad = await ask('/api/parse-task', { text: 'x' });
  ok(bad.status === 'FAILED' && n === 2 && /could be used/.test(bad.error), `…and then given up (tries ${n}, ${bad.error})`);
  pc.answer = () => ({ status: 504, error: 'Emily did not wake.' });
  ok((await ask('/api/query', { text: 'x' })).error === 'Emily did not wake.', "the Pi's own reason reaches the person");
  pc.answer = () => ({ status: 404, error: 'x' });
  ok(/plain is not installed/.test((await ask('/api/query', { text: 'x' })).error), 'a missing model is named');

  // ── What a door refuses ────────────────────────────────────────────────────
  ok((await req('POST', '/api/query', A, { text: '   ' })).status === 400, 'a blank question is refused');
  ok((await req('POST', '/api/query', A, { text: 'x'.repeat(LIMITS.query + 1) })).status === 400, 'one over the limit is refused');
  ok((await req('POST', '/api/query', A, { text: 'x', idempotency_key: 'k'.repeat(201) })).status === 400, 'a key that cannot be honoured is refused');
  ok((await req('POST', '/api/query', A, '{')).status === 400, 'a body that is not JSON is refused');
  ok((await req('POST', '/api/parse-document', A, { content: 'x'.repeat(300_000) })).status === 413, 'an oversized body is refused');

  // ── One request, one run; ten waiting per person; nobody jumps or blocks ───
  let release; pc.hold = new Promise((r) => { release = r; });
  pc.answer = () => 'ok';
  const from = pc.chats.length;
  const k1 = await req('POST', '/api/query', A, { text: 'a0', idempotency_key: 'same' });
  const k2 = await req('POST', '/api/query', A, { text: 'a0', idempotency_key: 'same' });
  ok(k1.json.job_id === k2.json.job_id && k2.headers.get('idempotent-replay') === 'true', 'the same key answers with the same job');
  ok((await req('POST', '/api/query', B, { text: 'b0', idempotency_key: 'same' })).json.job_id !== k1.json.job_id, "…but never with another person's");
  for (let i = 1; i < 10; i++) await req('POST', '/api/query', A, { text: `a${i}` });
  ok((await req('POST', '/api/query', A, { text: 'a10' })).status === 429, 'an eleventh waiting question is refused');
  ok((await req('POST', '/api/query', A, { text: 'a10', idempotency_key: 'later' })).status === 429, '…with a key too');
  const c = await req('POST', '/api/query', C, { text: 'c0' });
  const waiting = (await req('GET', '/api/jobs?status=PENDING', A)).json;
  ok((await req('DELETE', `/api/jobs/${waiting[0].id}`, A)).status === 200, 'a waiting question can be taken back');
  release(); pc.hold = null;
  await until(c.json.job_id, C);
  for (const end = Date.now() + 5000; Date.now() < end && (await req('GET', '/api/jobs', A)).json.some((j) => j.status !== 'DONE' && j.status !== 'FAILED');) await new Promise((r) => setTimeout(r, 40));
  const asked = pc.chats.slice(from).map((x) => x.messages[1].content);
  ok(asked.filter((t) => t === 'a0').length === 1, 'the repeated request ran once');
  ok(!asked.includes('a9'), 'the one taken back never ran');
  ok(asked.indexOf('b0') <= 3 && asked.indexOf('c0') <= 3, `B and C do not wait behind A's ten (order: ${asked.join(' ')})`);
  ok((await req('POST', '/api/query', A, { text: 'again', idempotency_key: 'later' })).status === 202, 'a refusal for being full is not remembered under its key');

  // ── A PC that is in use, or gone ───────────────────────────────────────────
  await new Promise((r) => setTimeout(r, 200));
  const isWaiting = (j) => j?.status === 'WAITING';
  for (const away of ['busy', 'gone']) {
    pc.away = away;
    const chats = pc.chats.length;
    const w = await req('POST', '/api/query', A, { text: `while ${away}` });
    const taken = await req('POST', '/api/query', A, { text: `taken back while ${away}` });
    ok(isWaiting(await until(w.json.job_id, A, isWaiting)), `a question waits while the PC is ${away}`);
    await until(taken.json.job_id, A, isWaiting);
    await new Promise((r) => setTimeout(r, 200));
    ok(pc.line?.waiting.length === 2 && !/while|taken/.test(JSON.stringify(pc.line)), `the PC is told what is in line by name only (got ${JSON.stringify(pc.line)})`);
    await req('DELETE', `/api/jobs/${taken.json.job_id}`, A);
    await new Promise((r) => setTimeout(r, 400));
    ok(isWaiting(await job(w.json.job_id, A)) && pc.chats.length === chats, '…and nothing is sent to it meanwhile');
    pc.away = null;
    ok((await until(w.json.job_id, A)).status === 'DONE', '…and is answered once it is free');
    ok(!pc.chats.slice(chats).some((x) => /taken back/.test(x.messages[1].content)), '…but not one that was taken back');
  }
  pc.refuse = 3;
  ok((await ask('/api/query', { text: 'refused' })).status === 'DONE', 'being turned away because a game just started is not a failed attempt');
  pc.cut = 'once';
  ok((await ask('/api/query', { text: 'cut off' })).status === 'DONE', 'a question cut off by a restart of the PC is asked again');
  pc.cut = 'always';
  ok(/could not be reached/.test((await ask('/api/query', { text: 'cut off' })).error), '…once, so it cannot loop');
  pc.cut = false;
  pc.away = 'gone';
  const old = await req('POST', '/api/query', A, { text: 'too old' });
  await until(old.json.job_id, A, isWaiting);
  db.prepare("UPDATE jobs SET created_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now', '-13 hours') WHERE id = ?").run(old.json.job_id);
  ok(/12 hours/.test((await until(old.json.job_id, A)).error), 'a question the PC never came back for ends with the reason');
  pc.away = null;
  const versions = pc.versions;
  const h = await Promise.all(Array.from({ length: 8 }, () => fetch(`${BASE}/health`).then((r) => r.json())));
  ok(h.every((x) => x.status === 'ok') && pc.versions - versions <= 1, `eight health probes cost the PC at most one request (got ${pc.versions - versions})`);
  ok(h.every((x) => !JSON.stringify(x).includes('127.0.0.1')), 'health does not tell the public where the PC is');

  // ── The declarations hold ──────────────────────────────────────────────────
  await checkDeclaredDatasets({ ok, doc: DATASETS, base: `${BASE}/api`, fetchOpts: { headers: { Authorization: `Bearer ${A}` } } });
  const act = await req('GET', '/api/activity', A);
  ok(checkActivityDoc(act.json) === null && act.json.activity.length > 5, 'the activity document holds to the contract');
  ok(!JSON.stringify(act.json).includes('segregate'), 'the activity trail says something was asked, not what');
  ok((await req('GET', '/api/nope', A)).status === 404, 'an unknown path is a JSON 404');

  // ── A restart in the middle ────────────────────────────────────────────────
  const put = db.prepare("INSERT INTO jobs (id, user_id, capability, status, payload, attempts) VALUES (?, '1', 'query', 'IN_PROGRESS', ?, ?)");
  const payload = JSON.stringify({ input: { text: 'interrupted', model: 'standard' }, when: { day: '2027-01-01', time: '10:00' } });
  put.run('once', payload, 1); put.run('twice', payload, 2);
  db.close();
  const second = startServer({ cwd: BACKEND, port: 3995 + 100, service: 'lazuros', env });
  const up = await second.ready();
  ok(up.ok, `a second start on the same database comes up (${up.why ?? ''})`);
  ok((await until('once', A)).status === 'DONE', 'a job cut off by a restart runs again');
  const gone = await job('twice', A);
  ok(gone.status === 'FAILED' && /restarted twice/.test(gone.error), 'one cut off twice is given up, so it cannot loop');
  second.stop();
  const bare = startServer({ cwd: BACKEND, port: 3995 + 101, service: 'lazuros', env: { ...env, DB_PATH: join(tmp, 'bare.db'), OLLAMA_URL: '' } });
  await bare.ready();
  const bh = await (await fetch(`${bare.base}/health`)).json();
  ok(bh.degraded === 'no AI computer set', 'with no AI computer set, the systems panel says so');
  const br = await fetch(`${bare.base}/api/query`, { method: 'POST', headers: { Authorization: `Bearer ${A}`, 'Content-Type': 'application/json' }, body: '{"text":"x"}' });
  ok(br.status === 503, '…and a question is refused instead of queued for ever');
  bare.stop();

  // ── Dates and times ────────────────────────────────────────────────────────
  const times = { '3pm': '15:00', '12am': '00:00', '12:30 PM': '12:30', '9:05': '09:05', '15:00:00': '15:00', 15: null, '13pm': null, '24:00': null, noon: null };
  for (const [t, want] of Object.entries(times)) ok(cleanTime(t) === want, `time '${t}' reads as ${want} (got ${cleanTime(t)})`);
  ok(cleanDate('2027-02-29') === null && cleanDate('2028-02-29') === '2028-02-29', 'a date must exist');
  ok(cleanItems(Array.from({ length: 500 }, () => ({ title: 'x' }))).length === 100, 'a runaway list is cut at 100');
  ok(/today, Tuesday = 2026-12-22/.test(calendar('2026-12-22')) && /\nFriday = 2026-12-25/.test(calendar('2026-12-22')), 'the model is given the dates to look up');
} catch (e) { crashed(e); } finally { fake.close(); done(); }
