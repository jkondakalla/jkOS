// angelos.smoke.mjs — boots the real server in front of made-up feeds and a stand-in for LazurOS.
//
// What must hold: articles about one event become one story and stay it after a refresh; the most
// reputable outlet's headline leads; a report is asked for with the reader's own session, says
// whether it was written or quoted, and is there without any AI; looking at headlines never costs
// AI work; hostile feeds bring no script, no foreign scheme and no way into the home network.
//
//   node apps/angelos/backend/test/angelos.smoke.mjs
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { smoke, forgeTokens, checkDeclaredDatasets } from '../../../../test/lib/smoke.mjs';

const BACKEND = join(dirname(fileURLToPath(import.meta.url)), '..');
const require = createRequire(join(BACKEND, 'package.json'));
const Database = require('better-sqlite3');
const { DATASETS } = require('./docs.js');
const { parseFeed } = require('./src/feeds.js');
const { robotsAllow, articleText, allowedHost } = require('./src/pages.js');
const { fetchPicture, pictureHost, sized } = require('./src/pictures.js');
const { SOURCES, REPUTE, OPEN, PICTURES } = require('./src/sources.js');
const { cluster, tell } = require('./src/stories.js');
const { quoted } = require('./src/reports.js');

const PORT = 3978;
const BASE = `http://127.0.0.1:${PORT}`;
const { tmp, ok, boot, crashed, done } = smoke('angelos.smoke');
const DB_PATH = join(tmp, 'angelos.db');
const { publicKey, mkToken } = forgeTokens();
const scope = ['angelos:read', 'angelos:write'], aud = ['angelos', 'lazuros'];
const A = mkToken({ sub: 1, role: 'admin', scope, aud }), B = mkToken({ sub: 2, role: 'user', scope, aud });
const READER = mkToken({ sub: 3, role: 'user', scope: ['angelos:read'], aud }), ELSEWHERE = mkToken({ sub: 1, role: 'admin', scope, aud: ['kouros'] });

// ── Made-up feeds: a judge's ruling everywhere, a tax vote only on the left, one lone recipe ──
const ago = (min) => new Date(Date.now() - min * 60_000).toUTCString();
const item = (title, summary, min, link = `https://news.example/${encodeURIComponent(title)}`, more = '') => `<item><title>${title}</title><description>${summary}</description><link>${link}</link><pubDate>${ago(min)}</pubDate>${more}</item>`;
const thumb = (url) => `<media:thumbnail width="240" url="${url}"/>`;
const RULING = {
  reuters: item('Judge blocks harbor dredging permit in Calder Bay', '', 50), bbc: item('Calder Bay harbor dredging blocked by judge', 'A judge blocked the Calder Bay harbor dredging permit on Tuesday. The port called it a setback.', 40, undefined, thumb('https://ichef.bbci.co.uk/ace/standard/240/harbor.jpg')),
  fox: item('Judge halts Calder Bay harbor dredging permit', 'The dredging permit for Calder Bay harbor was halted.', 30), vox: item('Why a judge stopped the Calder Bay harbor dredging', 'The Calder Bay dredging permit, explained.', 20),
};
const LEFT = Object.fromEntries(['vox', 'slate', 'huffpost', 'npr', 'jacobin'].map((s, i) => [s, item(`Senate rejects windfall orchard tax amendment ${['again', 'narrowly', 'overnight', 'finally', 'Wednesday'][i]}`, 'The windfall orchard tax amendment failed in the Senate.', 60 + i)]));
const extra = { espn: item('Lantern festival recipe for almond biscuits', 'Almonds, flour and patience.', 5, undefined, thumb('https://192.168.1.214/printer.jpg')) };
const hits = [], photos = [];
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(400, 7)]);
let feedsUp = true;
const feeds = createServer((req, res) => {
  const [, id, n] = req.url.split('/');
  hits.push(req.url);
  if (id.startsWith('picture?')) { photos.push(decodeURIComponent(id.slice(8))); return res.writeHead(200, { 'content-type': 'text/html' }).end(JPEG); }
  if (!feedsUp) return res.writeHead(503).end();
  const body = n === '0' ? [RULING[id], LEFT[id], extra[id]].filter(Boolean).join('') : '';
  if (req.headers['if-none-match'] === `"${id}"`) return res.writeHead(304).end();
  res.writeHead(200, { 'content-type': 'application/rss+xml', etag: `"${id}"` }).end(`<rss><channel>${body}</channel></rss>`);
});
const ai = { asked: [], fail: false, polls: 0 };
const lazuros = createServer((req, res) => {
  const chunks = [];
  req.on('data', (c) => chunks.push(c)).on('end', () => {
    const json = (code, o) => res.writeHead(code, { 'content-type': 'application/json' }).end(JSON.stringify(o));
    if (req.method === 'POST') { ai.asked.push({ path: req.url, auth: req.headers.authorization, body: JSON.parse(Buffer.concat(chunks)) }); return json(202, { job_id: 'j1' }); }
    if (++ai.polls === 1) return json(200, [{ status: 'WAITING' }]);
    json(200, [ai.fail ? { status: 'FAILED', error: 'no model' } : { status: 'DONE', result: { summary: 'A judge stopped the dredging.', points: [{ text: 'The port objects.', refs: [2] }], differ: '', unclear: 'When it resumes.', quotes: [] } }]);
  });
});
for (const s of [feeds, lazuros]) { await new Promise((r) => s.listen(0, '127.0.0.1', r)); s.unref(); }
const url = (s) => `http://127.0.0.1:${s.address().port}`;

const req = async (method, path, token = A, body, headers = {}) => {
  const r = await fetch(BASE + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...headers }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, json: await r.json().catch(() => null) };
};
const until = async (f, ms = 8000) => { for (const end = Date.now() + ms; Date.now() < end; await new Promise((r) => setTimeout(r, 60))) { const v = await f(); if (v) return v; } return null; };

try {
  // ── The parts that meet strangers' bytes ───────────────────────────────────
  const one = (x) => parseFeed(`<rss>${x}</rss>`)[0];
  ok(one(item('Council &amp;amp; mayor agree on &lt;b&gt;budget&lt;/b&gt; plan', '<![CDATA[<p>Text<script>alert(1)</script></p>]]>', 1))?.title === 'Council & mayor agree on budget plan', 'markup and double escapes come out as plain text');
  ok(!/[<>]/.test(one(item('Council and mayor agree on budget', '<![CDATA[<img src=x onerror=alert(1)>Hello there]]>', 1)).summary), 'no tag survives in a summary');
  ok(!one(item('A headline long enough to keep', 'x', 1, 'javascript:alert(1)')) && !one(item('A headline long enough to keep', 'x', 1, 'https://user:pw@news.example/')), 'only plain https links are kept');
  ok(one(item('A headline long enough to keep', 'x', 1, 'http://news.example/a'))?.url === 'https://news.example/a', 'an http link is raised to https');
  ok(parseFeed('<feed><entry><title>An Atom headline of some length</title><link rel="alternate" href="https://a.example/1"/><updated>2026-12-23T10:00:00Z</updated></entry></feed>').length === 1, 'Atom reads too');
  ok(one(`<item><title>US and China agree on trade pact - Reuters</title><source url="https://www.reuters.com">Reuters</source><description>&lt;a&gt;x&lt;/a&gt;</description><link>https://news.google.com/x</link><pubDate>${ago(1)}</pubDate></item>`)?.title === 'US and China agree on trade pact', "Google News' outlet suffix is dropped");
  const listed = (t) => one(`<item><title>${t.replaceAll('&', '&amp;')} - AP News</title><source url="https://apnews.com">AP News</source><link>https://news.google.com/x</link><pubDate>${ago(1)}</pubDate></item>`);
  const PAGES = ['U.S. News: Top U.S. News Today', 'NFL Scores, News & Stats | Latest Super Bowl News', 'Los Angeles Chargers Sports News & Analysis', 'Minnesota Timberwolves at Milwaukee Bucks - NBA Game Summary',
    "Connecticut Huskies men's basketball", 'Oil and gas industry', 'The Briefing with Jen Psaki – 12/23/26', 'Benjamin Netanyahu', 'Middle East and north Africa'];
  ok(PAGES.every((t) => !listed(t)), `a topic page's name is no headline (kept: ${PAGES.filter(listed).join('; ')})`);
  const REAL = ['AI can help manage your finances. Banks have concerns', 'The complicated politics of Clint Eastwood', '2027: The year of unfinished wars?', 'EXCLUSIVE: GTCR nears deal to acquire Applied Systems, sources say'];
  ok(REAL.every(listed), `and a real one is kept (lost: ${REAL.filter((t) => !listed(t)).join('; ')})`);
  ok(one(item('Senate Passes Farm Bill After Long Night', 'x', 1)), "an outlet's own feed may write in capitals");
  ok(one(`<item><title>From the far future with love</title><link>https://a.example/</link><pubDate>Fri, 01 Jan 2100 00:00:00 GMT</pubDate></item>`).at <= Date.now(), 'a date in the future counts as now');
  const t0 = Date.now(); parseFeed('<item>'.repeat(200_000)); parseFeed(`<item><link ${'a '.repeat(500_000)}`); ok(Date.now() - t0 < 1500, 'a hostile feed cannot stall the parser');

  ok(allowedHost('bbc', 'https://www.bbc.com/news/1') && !allowedHost('bbc', 'https://192.168.1.214/') && !allowedHost('bbc', 'https://notbbc.com/') && !allowedHost('bbc', 'http://www.bbc.com/') && !allowedHost('bbc', 'https://www.bbc.com:8443/') && !allowedHost('ap', 'https://apnews.com/x'), 'pages are opened only at an outlet\'s own https host');
  const robots = 'User-agent: BadBot\nDisallow: /\n\nUser-agent: *\nDisallow: /private\nDisallow: /*.json$\nAllow: /private/open\n';
  ok(robotsAllow(robots, '/news/a') && !robotsAllow(robots, '/private/x') && robotsAllow(robots, '/private/open/1') && !robotsAllow(robots, '/a.json') && !robotsAllow('User-agent: *\nDisallow: /', '/a'), 'robots.txt is obeyed, the longest rule winning');
  ok(articleText('<nav><p>Navigation that is long enough to be mistaken for an article.</p></nav><article><p>The council voted on Tuesday to close the bridge for repairs until May.</p><p>Sign up for our newsletter to get the best stories every single morning.</p></article>').join('|') === 'The council voted on Tuesday to close the bridge for repairs until May.', "only the article's own paragraphs are read");

  // ── Pictures ───────────────────────────────────────────────────────────────
  const pic = (x) => one(item('A headline long enough to keep', '', 1, undefined, x))?.picture;
  ok(pic('<media:content url="https://a.example/big.jpg" width="4000"/><media:content url="https://a.example/mid.jpg?a=1&amp;b=2" width="1024"/><media:thumbnail url="https://a.example/s.jpg" width="75"/>') === 'https://a.example/mid.jpg?a=1&b=2', 'of the sizes a feed offers, the one that fits a phone');
  ok(pic('<media:content url="https://a.example/v.m3u8" type="video/mp4"/><enclosure url="https://a.example/a.mp3" type="audio/mpeg"/>') === null, 'a film or a sound is no picture');
  ok(pic('<content:encoded><![CDATA[<p><img src="https://a.example/in.jpg" alt="x"></p>]]></content:encoded>') === 'https://a.example/in.jpg', 'else the first one in its text');
  ok(pic(`${thumb('https://a.example/x.jpg')}<media:description>GRAPHIC CONTENT - rescue workers at the site</media:description>`) === null, 'a picture its outlet warns of is not shown');
  ok(!pic(thumb('javascript:alert(1)')) && !pic(thumb('https://u:p@a.example/x.jpg')), 'only a plain https address is kept');
  ok(pictureHost('bbc', 'https://ichef.bbci.co.uk/x.jpg') && !['https://192.168.1.214/x.jpg', 'http://ichef.bbci.co.uk/x', 'https://ichef.bbci.co.uk:8443/x', 'https://x.ichef.bbci.co.uk/x', 'https://ichef.bbci.co.uk.evil.example/x', 'https://a57.foxnews.com/x', null].some((u) => pictureHost('bbc', u)) && !pictureHost('ap', 'https://apnews.com/x.jpg'), "a picture is fetched only from the outlet's own picture host");
  const answers = (...l) => { const asked = []; return { asked, get: async (u) => { asked.push(u); return l[asked.length - 1]; } }; };
  const fails = (a) => fetchPicture('bbc', 'https://ichef.bbci.co.uk/x.jpg', a.get).then(() => false, () => true);
  const away = answers(new Response(null, { status: 302, headers: { location: 'http://192.168.1.214/' } }), new Response(JPEG));
  ok(await fails(away) && away.asked.length === 1, 'and a redirect to anywhere else is not followed');
  ok(await fails(answers(new Response('<script>alert(1)</script>'.repeat(20), { headers: { 'content-type': 'image/jpeg' } }))), 'a page that calls itself a picture is refused');
  ok(await fails(answers(new Response(Buffer.concat([JPEG, Buffer.alloc(3_100_000)])))), 'and so is one too large');
  ok(sized('https://ichef.bbci.co.uk/ace/standard/240/a/b.jpg') === 'https://ichef.bbci.co.uk/ace/standard/800/a/b.jpg', "BBC's stamp is asked for in a size worth showing");

  // ── The outlet table ───────────────────────────────────────────────────────
  const ids = new Set(SOURCES.map((s) => s.id));
  ok(ids.size === SOURCES.length && [...REPUTE, ...Object.keys(OPEN), ...Object.keys(PICTURES)].every((id) => ids.has(id)), 'every ranked or readable outlet is in the table, once');
  ok(SOURCES.every((s) => s.feeds.every((f) => f.url.startsWith('https://')) && [null, -2, -1, 0, 1, 2].includes(s.lean)), 'feeds are https and leanings on the scale');
  ok(['ap', 'usatoday'].every((id) => /site%3A[a-z.]+%2F(article|story)%20/.test(SOURCES.find((s) => s.id === id).feeds[0].url)), 'an outlet whose articles have a path is asked for those alone');
  ok(REPUTE[0] === 'ap' && REPUTE[1] === 'reuters', 'the wires come first');
  ok(quoted([{ n: 1, text: [] }, { n: 2, text: ['The U.S. Treasury agreed. Then it rained. Nobody came.'] }]).summary === 'The U.S. Treasury agreed. Then it rained.', 'a quoted report takes whole sentences');
  ok(cluster([{ id: 'a', title: 'Trump signs order', at: 0 }, { id: 'b', title: 'Storm hits coast', at: 0 }]).length === 2 && typeof tell === 'function', 'unrelated headlines stay apart');

  const env = { DB_PATH, JKOS_APP_ID: 'angelos', JKOS_AUTH_PUBLIC_KEY: publicKey, JKOS_AUTH_ISSUER: 'jkos-auth', ANGELOS_FEEDS_BASE: url(feeds), LAZUROS_URL: url(lazuros) };
  const server = await boot({ cwd: BACKEND, port: PORT, service: 'angelos', env });
  ok(hits.length === 0, 'nothing is fetched until somebody reads');

  // ── Who gets in ────────────────────────────────────────────────────────────
  ok((await req('GET', '/api/stories', null)).status === 401 && (await req('GET', '/api/stories', ELSEWHERE)).status === 401, 'reading needs a session made for this app');
  ok((await req('POST', '/api/reports', READER, {})).status === 403 && (await req('PATCH', '/api/settings', READER, { ai: false })).status === 403, 'a read-only token cannot ask for reports or change settings');
  ok((await req('POST', '/api/reports', A, undefined, { 'Content-Type': 'application/x-www-form-urlencoded' })).status === 415, 'a plain form post is refused');
  ok(hits.length === 0, 'no refused request reached a feed');

  // ── Stories ────────────────────────────────────────────────────────────────
  const top = (await req('GET', '/api/stories')).json;
  const ruling = top.find((s) => /Calder/.test(s.title)), tax = top.find((s) => /orchard/.test(s.title));
  ok(top.length === 3 && ruling?.sources === 4 && tax?.sources === 5, `three events make three stories (got ${JSON.stringify(top.map((s) => [s.title, s.sources]))})`);
  ok(ruling.source === 'Reuters' && ruling.left === 1 && ruling.center === 2 && ruling.right === 1, 'the wire leads, and the sides are counted by outlet');
  ok(/A judge blocked/.test(ruling.summary), 'with no line of its own from Reuters, the next best outlet\'s is used');
  ok(ruling.picture === 'BBC' && tax.picture === null, 'the best outlet that has a picture lends it, and says whose it is');
  ok(top.find((s) => s.source === 'ESPN').picture === null && !JSON.stringify(top).includes('192.168'), 'an address on the home network is no picture');
  ok(photos.length === 0, 'and none is fetched until it is asked for');
  const shot = () => fetch(`${BASE}/api/picture/${ruling.id}`, { headers: { Authorization: `Bearer ${A}` } });
  const [p1, p2] = await Promise.all([shot(), shot()]);
  ok(p1.status === 200 && Buffer.from(await p1.arrayBuffer()).equals(JPEG) && p1.headers.get('content-type') === 'image/jpeg', 'a picture comes through this server, called what its bytes are');
  ok(p1.headers.get('x-content-type-options') === 'nosniff' && /sandbox/.test(p1.headers.get('content-security-policy')) && /private/.test(p1.headers.get('cache-control')), 'and nothing in it can run');
  ok(p2.status === 200 && photos.join() === 'https://ichef.bbci.co.uk/ace/standard/800/harbor.jpg', 'two readers at once cost the outlet one request');
  ok((await req('GET', `/api/picture/${tax.id}`)).status === 404 && (await req('GET', '/api/picture/nope')).status === 404 && (await req('GET', `/api/picture/${ruling.id}`, null)).status === 401, 'no picture is a 404, and no session is a 401');
  ok(tax.missed === 'right' && ruling.missed === null, 'a story one side skips says so');
  ok((await req('GET', '/api/stories?view=missed')).json.length === 1 && (await req('GET', '/api/stories?view=sports')).json[0]?.source === 'ESPN', 'views narrow the list');
  ok((await req('GET', '/api/stories?q=harbor%20judge')).json.length === 1 && (await req('GET', '/api/stories?view=nope')).status === 400, 'search needs every word, and an unknown view is refused');
  const n = hits.length;
  await req('GET', '/api/stories');
  ok(hits.length === n, 'a second reader soon after costs no new round');
  ok(ai.asked.length === 0, 'reading headlines never costs AI work');

  // ── Following is each person's own ─────────────────────────────────────────
  ok((await req('PATCH', '/api/settings', A, { topics: [' harbor  dredging ', 'Harbor dredging'] })).json?.topics.length === 1, 'topics are tidied and kept once');
  ok((await req('GET', '/api/stories?view=following')).json.length === 1 && (await req('GET', '/api/stories?view=following', B)).json.length === 0, "one person's topics are not another's");
  ok((await req('PATCH', '/api/settings', A, { topics: Array(31).fill('x') })).status === 400 && (await req('PATCH', '/api/settings', A, { ai: 'yes' })).status === 400, 'settings are checked');

  // ── Reports ────────────────────────────────────────────────────────────────
  const report = async (id, t = A) => (await req('GET', `/api/report/${id}`, t)).json;
  await req('PATCH', '/api/settings', B, { ai: false });
  await req('POST', '/api/reports', B, { story: tax.id });
  const plain = await until(async () => { const r = await report(tax.id, B); return r.how && r; });
  ok(plain?.how === 'quoted' && /orchard/.test(plain.summary) && plain.cited.length === 5 && ai.asked.length === 0, 'with AI off the report is the outlets\' own sentences, and says so');
  await req('POST', '/api/reports', A, { story: ruling.id, ai: false });
  ok(await until(async () => (await report(ruling.id)).how === 'quoted') && ai.asked.length === 0, "the suite's AI switch, sent along, is honoured too");
  await until(async () => (await report(ruling.id)).state === 'idle');
  await req('POST', '/api/reports', A, { story: ruling.id });
  const states = new Set();
  const written = await until(async () => { const r = await report(ruling.id); states.add(r.state); return r.how === 'written' && r; });
  ok(written?.summary === 'A judge stopped the dredging.' && written.unclear === 'When it resumes.' && written.cited[0].source === 'Reuters', 'the written report arrives, on numbered sources, the wire first');
  ok(states.has('waiting'), 'and says while it waits for the AI computer');
  ok(ai.asked[0]?.path === '/api/write-report' && ai.asked[0].auth === `Bearer ${A}` && /^\[1\] Reuters: Judge blocks/.test(ai.asked[0].body.content), "LazurOS is asked with the reader's own session");
  ok((await req('GET', '/api/stories')).json.find((s) => s.id === ruling.id)?.summary === written.summary, 'the list then shows the report\'s summary');
  await until(async () => (await report(ruling.id)).state === 'idle');
  await req('POST', '/api/reports', A, { story: ruling.id });
  await new Promise((r) => setTimeout(r, 200));
  ok(ai.asked.length === 1, 'a report that still fits its story is not written twice');
  ai.fail = true;
  await req('POST', '/api/reports', A, {});
  ok(await until(async () => ai.asked.length === 3 && (await report(tax.id)).state === 'idle'), 'the brief asks only for what is missing');
  ok((await report(tax.id)).how === 'quoted', 'and when the AI fails, the quoted report stays');
  ok((await req('POST', '/api/reports', A, { story: 'nope' })).status === 404 && (await req('GET', '/api/report/nope')).status === 404, 'an unknown story is 404');
  await checkDeclaredDatasets({ ok, doc: DATASETS, base: `${BASE}/api`, params: { id: ruling.id }, fetchOpts: { headers: { Authorization: `Bearer ${A}` } } });

  // ── Nothing about reading is kept, and a restart changes nothing ───────────
  const db = new Database(DB_PATH);
  ok(db.prepare("SELECT group_concat(name) AS n FROM pragma_table_list WHERE schema = 'main' AND name NOT LIKE 'sqlite%'").get().n.split(',').sort().join() === 'articles,feeds,reports,settings', 'there is no table of who read what');
  let refused = false; try { db.prepare("INSERT INTO articles (id, source, title, url, at) VALUES ('x', 'bbc', 't', 'javascript:1', 1)").run(); } catch { refused = true; }
  ok(refused, 'the database itself refuses a link that is not https');
  let refused2 = false; try { db.prepare("INSERT INTO articles (id, source, title, url, at, picture) VALUES ('x', 'bbc', 't', 'https://a.example/', 1, 'http://192.168.1.214/')").run(); } catch { refused2 = true; }
  ok(refused2, 'or a picture that is not');
  db.prepare("INSERT INTO articles (id, source, title, url, at) VALUES ('page', 'ap', 'U.S. News: Top U.S. News Today', 'https://news.google.com/p', ?)").run(Date.now());
  server.stop();
  feedsUp = false;
  await new Promise((r) => setTimeout(r, 300));
  await boot({ cwd: BACKEND, port: PORT, service: 'angelos', env });
  const again = (await req('GET', '/api/stories')).json;
  ok(again.length === 3 && again.find((s) => s.id === ruling.id)?.report === true, 'after a restart with the feeds down, the same stories and reports are there, and no page kept from before');
  ok(/feeds are failing/.test((await req('GET', '/health', null)).json?.degraded ?? ''), 'and health says the feeds are failing');
  // A database from before there were pictures.
  const old = join(tmp, 'old.db'), was = new Database(old);
  was.exec("CREATE TABLE articles (id TEXT PRIMARY KEY, source TEXT NOT NULL, section TEXT, title TEXT NOT NULL, summary TEXT NOT NULL DEFAULT '', url TEXT NOT NULL, at INTEGER NOT NULL, story TEXT); CREATE TABLE feeds (url TEXT PRIMARY KEY, etag TEXT, modified TEXT, ok_at INTEGER, problem TEXT); INSERT INTO articles (id, source, title, url, at) VALUES ('x', 'bbc', 't', 'https://a.example/', 1); INSERT INTO feeds (url, etag) VALUES ('f', 'e')");
  was.close();
  const now = require('./src/db.js').openDb(old);
  ok(now.prepare('SELECT picture FROM articles').get().picture === null && now.prepare('SELECT etag FROM feeds').get().etag === null, 'an older database keeps its articles, and its feeds are read again for their pictures');
} catch (e) { crashed(e); } finally { done(); }
