'use strict';
// recap.js — one listener's year, read from their own play history: how much, what, when, and
// how wide. In THEIR time zone, because "you listen most at 11 pm" is about their evening.
const { zonedParts } = require('@jkos/weave/server');
const { trackCoverUrl } = require('../art');
const { count, span } = require('./labels');

const DAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const hourLabel = (h) => `${h % 12 || 12} ${h < 12 ? 'am' : 'pm'}`;
const maxKey = (m) => [...m.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] ?? null;

/** The longest run of consecutive days, from sorted YYYY-MM-DD strings. PURE. */
function longestStreak(days) {
  let best = 0, run = 0, prev = null;
  for (const d of days) {
    const n = Date.parse(`${d}T00:00:00Z`) / 864e5;
    run = prev != null && n === prev + 1 ? run + 1 : 1;
    best = Math.max(best, run);
    prev = n;
  }
  return best;
}

function recap(db, userId, { year, zone }) {
  // A day either side, then the listener's own calendar decides.
  const from = `${year - 1}-12-31T00:00:00.000Z`, to = `${year + 1}-01-02T00:00:00.000Z`;
  const rows = db.prepare(`SELECT h.started_at AS at, h.ms_played AS ms, t.id, t.title, t.artist, t.album, t.albumartist, t.duration, t.cover_path
                             FROM history h LEFT JOIN tracks t ON t.id = CAST(h.item_ref AS INTEGER)
                            WHERE h.user_id = ? AND h.started_at >= ? AND h.started_at < ?`).all(userId, from, to);
  const books = db.prepare('SELECT started_at AS at, ms_played AS ms FROM book_history WHERE user_id = ? AND started_at >= ? AND started_at < ?').all(userId, from, to);

  const local = (at) => { const p = zonedParts(new Date(at), zone); return { day: p.iso, hour: p.hour }; };
  const days = new Set(), hours = new Map(), weekdays = new Map();
  const tracks = new Map(), artists = new Map(), albums = new Map();
  const add = (m, k, ms, seed) => { const e = m.get(k) || { ms: 0, ...seed }; e.ms += ms; m.set(k, e); };
  let music = 0, book = 0;

  const mark = (r) => {
    const { day, hour } = local(r.at);
    if (!day.startsWith(`${year}-`)) return false;
    const wd = new Date(`${day}T00:00:00Z`).getUTCDay();
    days.add(day);
    hours.set(hour, (hours.get(hour) || 0) + (r.ms || 0));
    weekdays.set(wd, (weekdays.get(wd) || 0) + (r.ms || 0));
    return true;
  };
  for (const r of rows) {
    if (!mark(r)) continue;
    const ms = r.ms || 0;
    music += ms;
    if (r.id == null) continue;   // no longer in the library: its time still counts, its name is gone
    const cover = r.cover_path ? r.id : null;
    add(tracks, r.id, ms, { title: r.title, artist: r.artist, cover, len: (r.duration || 0) * 1000 });
    if (r.artist) add(artists, r.artist, ms, { title: r.artist, cover });
    if (r.album) add(albums, `${r.albumartist || r.artist}\n${r.album}`, ms, { title: r.album, artist: r.albumartist || r.artist, cover });
  }
  for (const r of books) if (mark(r)) book += r.ms || 0;

  const top = (m, sub) => [...m.values()].sort((a, b) => b.ms - a.ms).slice(0, 5)
    .map((e, i) => ({ rank: i + 1, title: e.title, sub: sub(e), meta: span(e.ms / 1000), cover_url: trackCoverUrl(e.cover, e.cover != null) }));
  const topAlbums = top(albums, (e) => e.artist);
  const three = [...albums.values()].map((e) => e.ms).sort((a, b) => b - a).slice(0, 3).reduce((s, x) => s + x, 0);
  const hour = maxKey(hours), wd = maxKey(weekdays);
  const streak = longestStreak([...days].sort());

  return {
    year, empty: days.size === 0,
    title: `Your ${year}`,
    minutes: Math.round((music + book) / 60000),
    time_label: span((music + book) / 1000),
    music_label: span(music / 1000), books_label: span(book / 1000),
    days: days.size, streak, streak_label: count(streak, 'day'),
    artists: artists.size, albums: albums.size, tracks: tracks.size,
    width_label: `${count(artists.size, 'artist')} · ${count(albums.size, 'album')} · ${count(tracks.size, 'song')}`,
    // How narrow or wide the year was: the share of music that came from its three biggest albums.
    top_albums_share: music ? Math.round((three / music) * 100) / 100 : 0,
    share_label: music && albums.size > 3 ? `${Math.round((three / music) * 100)}% from your three biggest albums` : null,
    busiest_hour: hour, busiest_label: hour == null ? null : `${DAYS[wd]}s, and most of all around ${hourLabel(hour)}`,
    top_artists: top(artists, () => null), top_albums: topAlbums, top_tracks: top(tracks, (e) => e.artist),
  };
}

module.exports = { recap, longestStreak };
