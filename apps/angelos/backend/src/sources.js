'use strict';
// sources.js — every outlet AngelOS reads: where its feeds are and which way it leans.
//
// LEAN is an estimate, not a measurement: -2 left, -1 leans left, 0 centre, 1 leans right, 2 right,
// null for a specialist outlet nobody rates. It says nothing about accuracy, and the app calls it an
// estimate wherever it shows it.
//
// An outlet that offers no feed (Reuters) or turns feed readers away (AP) is read through Google
// News' public feed of that outlet, which Google offers to personal, non-commercial readers. Its
// links pass through Google on the way to the article. No outlet's refusal is worked around.
// Google lists an outlet's topic pages beside its articles, so where articles have a path of their own
// only that is asked for; feeds.js turns away the pages that are left.

const SECTIONS = ['world', 'us', 'politics', 'business', 'tech', 'science', 'health', 'sports', 'culture'];

const google = (site) => `https://news.google.com/rss/search?q=${encodeURIComponent(`site:${site} when:1d`)}&hl=en-US&gl=US&ceid=US:en`;
const bbc = (p) => `https://feeds.bbci.co.uk/${p}rss.xml`;
const nyt = (p) => `https://rss.nytimes.com/services/xml/rss/nyt/${p}.xml`;
const dow = (p) => `https://feeds.content.dowjones.io/public/rss/${p}`;
const fox = (p) => `https://moxie.foxnews.com/google-publisher/${p}.xml`;

/* id | name | country | lean | feeds: [url, section] */
const TABLE = [
  ['ap', 'AP News', 'US', 0, [[google('apnews.com/article')]]],
  ['reuters', 'Reuters', 'UK', 0, [[google('reuters.com')]]],
  ['bbc', 'BBC', 'UK', 0, [[bbc('news/')], [bbc('news/world/'), 'world'], [bbc('news/business/'), 'business'], [bbc('news/technology/'), 'tech'], [bbc('news/science_and_environment/'), 'science'], [bbc('sport/'), 'sports']]],
  ['npr', 'NPR', 'US', -1, [['https://feeds.npr.org/1001/rss.xml']]],
  ['pbs', 'PBS News', 'US', -1, [['https://www.pbs.org/newshour/feeds/rss/headlines']]],
  ['nyt', 'New York Times', 'US', -1, [[nyt('HomePage')], [nyt('World'), 'world'], [nyt('Politics'), 'politics'], [nyt('Business'), 'business'], [nyt('Technology'), 'tech']]],
  ['wapo', 'Washington Post', 'US', -1, [['https://feeds.washingtonpost.com/rss/politics', 'politics'], ['https://feeds.washingtonpost.com/rss/world', 'world']]],
  ['wsj', 'Wall Street Journal', 'US', 0, [[dow('RSSWorldNews'), 'world'], [dow('RSSUSnews'), 'us']]],
  ['usatoday', 'USA Today', 'US', -1, [[google('usatoday.com/story')]]],
  ['cnn', 'CNN', 'US', -1, [[google('cnn.com')]]],
  ['msnow', 'MS NOW', 'US', -2, [[google('ms.now')]]],
  ['abc', 'ABC News', 'US', -1, [['https://abcnews.go.com/abcnews/topstories']]],
  ['cbs', 'CBS News', 'US', -1, [['https://www.cbsnews.com/latest/rss/main']]],
  ['nbc', 'NBC News', 'US', -1, [['https://feeds.nbcnews.com/nbcnews/public/news']]],
  ['latimes', 'Los Angeles Times', 'US', -1, [['https://www.latimes.com/world-nation/rss2.0.xml']]],
  ['politico', 'Politico', 'US', -1, [['https://rss.politico.com/politics-news.xml', 'politics']]],
  ['thehill', 'The Hill', 'US', 0, [['https://thehill.com/feed/', 'politics']]],
  ['axios', 'Axios', 'US', 0, [['https://api.axios.com/feed/']]],
  ['semafor', 'Semafor', 'US', 0, [['https://www.semafor.com/rss.xml']]],
  ['time', 'Time', 'US', -1, [['https://time.com/feed/']]],
  ['newsweek', 'Newsweek', 'US', 0, [['https://www.newsweek.com/rss']]],
  ['csm', 'Christian Science Monitor', 'US', 0, [['https://rss.csmonitor.com/feeds/all']]],
  ['propublica', 'ProPublica', 'US', -1, [['https://www.propublica.org/feeds/propublica/main']]],
  ['bulwark', 'The Bulwark', 'US', -1, [['https://www.thebulwark.com/feed']]],
  ['vox', 'Vox', 'US', -2, [['https://www.vox.com/rss/index.xml']]],
  ['huffpost', 'HuffPost', 'US', -2, [['https://chaski.huffpost.com/us/auto/vertical/us-news']]],
  ['slate', 'Slate', 'US', -2, [['https://slate.com/feeds/all.rss']]],
  ['dailybeast', 'Daily Beast', 'US', -2, [['https://www.thedailybeast.com/arc/outboundfeeds/rss/articles/']]],
  ['motherjones', 'Mother Jones', 'US', -2, [['https://www.motherjones.com/feed/']]],
  ['newrepublic', 'The New Republic', 'US', -2, [['https://newrepublic.com/rss.xml']]],
  ['intercept', 'The Intercept', 'US', -2, [['https://theintercept.com/feed/?rss']]],
  ['jacobin', 'Jacobin', 'US', -2, [['https://jacobin.com/feed/']]],
  ['fox', 'Fox News', 'US', 2, [[fox('latest')], [fox('politics'), 'politics'], [fox('world'), 'world']]],
  ['nypost', 'New York Post', 'US', 1, [['https://nypost.com/feed/']]],
  ['washtimes', 'Washington Times', 'US', 1, [['https://www.washingtontimes.com/rss/headlines/news/politics/', 'politics'], ['https://www.washingtontimes.com/rss/headlines/news/world/', 'world']]],
  ['washex', 'Washington Examiner', 'US', 1, [['https://www.washingtonexaminer.com/feed'], ['https://www.washingtonexaminer.com/tag/news.rss']]],
  ['natreview', 'National Review', 'US', 1, [['https://www.nationalreview.com/feed/']]],
  ['dispatch', 'The Dispatch', 'US', 1, [['https://thedispatch.com/feed/']]],
  ['reason', 'Reason', 'US', 1, [['https://reason.com/feed/']]],
  ['justthenews', 'Just the News', 'US', 1, [['https://justthenews.com/rss.xml']]],
  ['dailywire', 'Daily Wire', 'US', 2, [['https://www.dailywire.com/feeds/rss.xml']]],
  ['breitbart', 'Breitbart', 'US', 2, [['https://feeds.feedburner.com/breitbart']]],
  ['federalist', 'The Federalist', 'US', 2, [['https://thefederalist.com/feed/']]],
  ['newsmax', 'Newsmax', 'US', 2, [['https://www.newsmax.com/rss/Newsfront/1/']]],
  ['dailycaller', 'Daily Caller', 'US', 2, [['https://dailycaller.com/feed/']]],
  ['freebeacon', 'Washington Free Beacon', 'US', 2, [['https://freebeacon.com/feed/']]],
  ['townhall', 'Townhall', 'US', 2, [['https://townhall.com/rss/tipsheet']]],
  ['blaze', 'Blaze Media', 'US', 2, [['https://www.theblaze.com/feeds/feed.rss']]],
  ['dailysignal', 'Daily Signal', 'US', 2, [['https://www.dailysignal.com/feed/']]],
  ['guardian', 'The Guardian', 'UK', -1, [[google('theguardian.com')]]],
  ['independent', 'The Independent', 'UK', -1, [['https://www.independent.co.uk/news/world/rss', 'world']]],
  ['sky', 'Sky News', 'UK', 0, [['https://feeds.skynews.com/feeds/rss/world.xml', 'world']]],
  ['economist', 'The Economist', 'UK', -1, [['https://www.economist.com/latest/rss.xml']]],
  ['telegraph', 'The Telegraph', 'UK', 1, [['https://www.telegraph.co.uk/rss.xml']]],
  ['dailymail', 'Daily Mail', 'UK', 2, [['https://www.dailymail.co.uk/news/index.rss']]],
  ['aljazeera', 'Al Jazeera', 'QA', -1, [['https://www.aljazeera.com/xml/rss/all.xml', 'world']]],
  ['dw', 'DW', 'DE', 0, [['https://rss.dw.com/rdf/rss-en-all', 'world']]],
  ['france24', 'France 24', 'FR', 0, [['https://www.france24.com/en/rss', 'world']]],
  ['cbc', 'CBC', 'CA', -1, [['https://www.cbc.ca/webfeed/rss/rss-topstories']]],
  ['abcau', 'ABC Australia', 'AU', -1, [['https://www.abc.net.au/news/feed/51120/rss.xml', 'world']]],
  ['toi', 'Times of India', 'IN', 0, [['https://timesofindia.indiatimes.com/rssfeedstopstories.cms', 'world']]],
  ['scmp', 'South China Morning Post', 'HK', 0, [['https://www.scmp.com/rss/91/feed', 'world']]],
  ['jpost', 'Jerusalem Post', 'IL', 0, [['https://www.jpost.com/rss/rssfeedsfrontpage.aspx', 'world']]],
  ['cnbc', 'CNBC', 'US', 0, [['https://www.cnbc.com/id/100003114/device/rss/rss.html', 'business']]],
  ['marketwatch', 'MarketWatch', 'US', 0, [[dow('mw_topstories'), 'business']]],
  ['bloomberg', 'Bloomberg', 'US', -1, [['https://feeds.bloomberg.com/markets/news.rss', 'business']]],
  ['ft', 'Financial Times', 'UK', 0, [['https://www.ft.com/world?format=rss', 'world']]],
  ['fortune', 'Fortune', 'US', 0, [['https://fortune.com/feed/', 'business']]],
  ['verge', 'The Verge', 'US', -1, [['https://www.theverge.com/rss/index.xml', 'tech']]],
  ['wired', 'Wired', 'US', -1, [['https://www.wired.com/feed/rss', 'tech']]],
  ['ars', 'Ars Technica', 'US', null, [['https://feeds.arstechnica.com/arstechnica/index', 'tech']]],
  ['techcrunch', 'TechCrunch', 'US', null, [['https://techcrunch.com/feed/', 'tech']]],
  ['engadget', 'Engadget', 'US', null, [['https://www.engadget.com/rss.xml', 'tech']]],
  ['register', 'The Register', 'UK', null, [['https://www.theregister.com/headlines.atom', 'tech']]],
  ['nature', 'Nature', 'UK', null, [['https://www.nature.com/nature.rss', 'science']]],
  ['livescience', 'Live Science', 'US', null, [['https://www.livescience.com/feeds.xml', 'science']]],
  ['sciencedaily', 'ScienceDaily', 'US', null, [['https://www.sciencedaily.com/rss/top/science.xml', 'science']]],
  ['stat', 'STAT', 'US', null, [['https://www.statnews.com/feed/', 'health']]],
  ['espn', 'ESPN', 'US', null, [['https://www.espn.com/espn/rss/news', 'sports']]],
  ['cbssports', 'CBS Sports', 'US', null, [['https://www.cbssports.com/rss/headlines/', 'sports']]],
  ['variety', 'Variety', 'US', null, [['https://variety.com/feed/', 'culture']]],
];

const SOURCES = TABLE.map(([id, name, country, lean, feeds]) => ({
  id, name, country, lean, google: feeds.some(([url]) => url.startsWith('https://news.google.com/')), feeds: feeds.map(([url, section = null]) => ({ url, section })),
}));
const BY_ID = new Map(SOURCES.map((s) => [s.id, s]));

/** Whose words come first: the headline a story wears, and who a report quotes. The wire services,
 *  then outlets with a record of straight reporting and corrections. */
const REPUTE = ['ap', 'reuters', 'bbc', 'pbs', 'npr', 'wsj', 'ft', 'economist', 'bloomberg', 'nyt', 'wapo', 'csm', 'propublica', 'nature', 'stat',
  'cbs', 'nbc', 'abc', 'dw', 'france24', 'cbc', 'abcau', 'guardian', 'aljazeera', 'latimes', 'politico', 'thehill', 'axios', 'cnbc', 'marketwatch', 'time', 'semafor', 'ars', 'cnn', 'usatoday', 'sky', 'espn'];
const rank = new Map(REPUTE.map((id, i) => [id, i]));
const repute = (id) => rank.get(id) ?? REPUTE.length;

/** Outlets whose article pages answer an honest reader, and the only hosts this server will open one
 *  on. A feed can carry any address; without this list it could point the server at the home network. */
const OPEN = {
  bbc: ['bbc.com', 'bbc.co.uk'], pbs: ['pbs.org'], npr: ['npr.org'], csm: ['csmonitor.com'], propublica: ['propublica.org'], stat: ['statnews.com'],
  cbs: ['cbsnews.com'], nbc: ['nbcnews.com'], dw: ['dw.com'], france24: ['france24.com'], cbc: ['cbc.ca'], abcau: ['abc.net.au'], thehill: ['thehill.com'],
  latimes: ['latimes.com'], cnbc: ['cnbc.com'], time: ['time.com'], semafor: ['semafor.com'], ars: ['arstechnica.com'], independent: ['independent.co.uk'],
  newsweek: ['newsweek.com'], fox: ['foxnews.com'],
};

/** Where each outlet keeps the pictures in its feed: whole host names, and the only ones pictures.js
 *  will fetch from. An outlet that is missing offers none, or keeps them where anyone may put one
 *  (Substack's host fetches any address it is given). */
const PICTURES = {
  bbc: ['ichef.bbci.co.uk'], npr: ['npr.brightspotcdn.com'], pbs: ['d3i6fh83elv35t.cloudfront.net'], nyt: ['static01.nyt.com'], wsj: ['images.wsj.net'],
  abc: ['s.abcnews.com'], nbc: ['media-cldnry.s-nbcnews.com'], latimes: ['ca-times.brightspotcdn.com'], thehill: ['thehill.com'],
  axios: ['images.axios.com'], semafor: ['img.semafor.com'], time: ['static.time.com'], propublica: ['www.propublica.org'], vox: ['platform.vox.com'],
  slate: ['compote.slate.com'], dailybeast: ['thedailybeast-thedailybeast-prod.web.arc-cdn.net'], motherjones: ['www.motherjones.com'], newrepublic: ['images.newrepublic.com'],
  intercept: ['theintercept.com'], jacobin: ['media.jacobin.com'], fox: ['a57.foxnews.com'], nypost: ['nypost.com'], washtimes: ['twt-thumbs.washtimes.com'],
  washex: ['www.washingtonexaminer.com'], natreview: ['www.nationalreview.com'], dispatch: ['thedispatch.com'], reason: ['d2eehagpk5cl65.cloudfront.net'],
  justthenews: ['justthenews.com'], federalist: ['thefederalist.com'], dailycaller: ['cdn01.dailycaller.com'], townhall: ['media.townhall.com'], blaze: ['www.theblaze.com'],
  dailysignal: ['static.dailysignalmedia.org'], independent: ['static.independent.co.uk'], sky: ['e3.365dm.com'], telegraph: ['www.telegraph.co.uk'],
  dailymail: ['i.dailymail.com', 'i.dailymail.co.uk'], france24: ['s.france24.com'], cbc: ['i.cbc.ca'], abcau: ['live-production.wcms.abc-cdn.net.au'], toi: ['static.toiimg.com'],
  scmp: ['cdn.i-scmp.com'], jpost: ['images.jpost.com'], marketwatch: ['images.mktw.net'], fortune: ['fortune.com'], verge: ['platform.theverge.com'], wired: ['media.wired.com'],
  ars: ['cdn.arstechnica.net'], engadget: ['www.engadget.com'], register: ['image.theregister.com'], livescience: ['cdn.mos.cms.futurecdn.net'], stat: ['www.statnews.com'],
  cbssports: ['sportshub.cbsistatic.com'], variety: ['variety.com'],
};

module.exports = { SOURCES, BY_ID, SECTIONS, REPUTE, OPEN, PICTURES, repute };
