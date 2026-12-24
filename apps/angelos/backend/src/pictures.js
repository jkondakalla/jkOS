'use strict';
// pictures.js — the picture of a story, fetched here and handed on, so that no outlet's server ever
// hears from a reader. Every picture is one its outlet put in its own feed.
//
// It goes only to a host in PICTURES, redirects included: a feed can carry any address, and without
// that list it could aim this server at the home network. What comes back is kept a while in memory,
// under the story's address and never under a person's name.
const { PICTURES } = require('./sources');
const { AGENT } = require('./feeds');

const MAX_BYTES = 3_000_000, KEEP = 40, SULK_MS = 10 * 60_000;

const pictureHost = (source, url) => {
  try { const u = new URL(url); return u.protocol === 'https:' && !u.port && !u.username && (PICTURES[source] ?? []).includes(u.hostname); } catch { return false; }
};

/** Three outlets put a picture's size in its address, and offer a stamp or the camera's own file. PURE. */
const sized = (url) => url
  .replace(/^(https:\/\/ichef\.bbci\.co\.uk\/ace\/standard\/)\d+\//, '$1800/')
  .replace(/^(https:\/\/npr\.brightspotcdn\.com\/.*\/resize\/)\d+x\d+!(\/.*?format\/)\w+/, '$1900$2jpeg')
  .replace(/^(https:\/\/static\.time\.com\/[^?]*).*/, '$1?width=1000');

/** What the bytes themselves say they are: a header can claim anything. PURE. */
function kind(b) {
  if (b.length > 100 && b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return 'image/jpeg';
  if (b.length > 100 && b.readUInt32BE(0) === 0x89504e47) return 'image/png';
  if (b.length > 100 && b.toString('latin1', 0, 4) === 'RIFF' && b.toString('latin1', 8, 12) === 'WEBP') return 'image/webp';
  return null;
}

async function fetchPicture(source, address, get = fetch) {
  let url = sized(address);
  for (let hop = 0; hop < 3; hop++) {
    if (!pictureHost(source, url)) throw new Error('not a host this outlet keeps pictures on');
    const r = await get(url, { redirect: 'manual', headers: { 'user-agent': AGENT, accept: 'image/jpeg, image/webp, image/png' }, signal: AbortSignal.timeout(8000) });
    if (r.status >= 300 && r.status < 400 && r.headers.get('location')) { await r.body?.cancel(); url = new URL(r.headers.get('location'), url).href; continue; }
    if (!r.ok) { await r.body?.cancel(); throw new Error(`answered ${r.status}`); }
    const parts = [];
    let size = 0;
    for await (const c of r.body) { if ((size += c.length) > MAX_BYTES) throw new Error('sent too much'); parts.push(c); }
    const body = Buffer.concat(parts), type = kind(body);
    if (!type) throw new Error('sent no picture');
    return { type, body };
  }
  throw new Error('too many redirects');
}

/** read({ source, url }) → { type, body }, or null. Asked twice at once it goes out once; what failed is let be a while. */
function createPictures(get) {
  const held = new Map();   // url → { at, job }, the last used at the end
  return {
    read({ source, url }) {
      let h = held.get(url);
      if (h?.failed && Date.now() - h.at > SULK_MS) h = undefined;
      if (!h) { h = { at: Date.now(), failed: false }; h.job = fetchPicture(source, url, get).catch(() => { h.failed = true; return null; }); }
      held.delete(url); held.set(url, h);
      if (held.size > KEEP) held.delete(held.keys().next().value);
      return h.job;
    },
  };
}

module.exports = { createPictures, fetchPicture, pictureHost, sized, kind };
