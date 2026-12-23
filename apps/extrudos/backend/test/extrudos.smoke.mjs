// extrudos.smoke.mjs — boots the real server in front of a pretend K2, with real RS256 tokens.
//
// What must hold: only an admin sees or moves the printer; there is no raw G-code door; every
// action is on a record the database itself will not let anyone change; the watcher pauses a print
// that keeps looking wrong, not one that looked wrong once; and it says when it cannot see.
//
//   node apps/extrudos/backend/test/extrudos.smoke.mjs
import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { smoke, forgeTokens } from '../../../../test/lib/smoke.mjs'
import { jpegSplitter, unpack } from '../src/camera.js'
import { sample, tiles } from '../src/detector.js'
import { Watch } from '../src/watch.js'
import { mockPrinter } from './mock-printer.mjs'

const BACKEND = join(dirname(fileURLToPath(import.meta.url)), '..')
const Database = createRequire(join(BACKEND, 'package.json'))('better-sqlite3')
const PORT = 3979
const BASE = `http://127.0.0.1:${PORT}`
const { tmp, ok: check, boot, crashed, done } = smoke('extrudos.smoke')
const ok = (cond, msg, got) => check(cond, got === undefined ? msg : `${msg} (got ${JSON.stringify(got)})`)
const DB_PATH = join(tmp, 'extrudos.db')
const { publicKey, mkToken } = forgeTokens()
const scope = ['extrudos:read', 'extrudos:write'], aud = ['extrudos']
const ADMIN = mkToken({ sub: 1, role: 'admin', scope, aud })
const OTHERS = {
  nobody: null, 'a normal user': mkToken({ sub: 2, role: 'user', scope, aud }), 'a guest': mkToken({ sub: 9, role: 'guest', scope, aud }),
  "another app's token": mkToken({ sub: 1, role: 'admin', scope, aud: ['kouros'] }),
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms))
async function until(f, ms = 6000) { for (const end = Date.now() + ms; Date.now() < end; await wait(50)) { const v = await f(); if (v) return v } return null }
async function req(method, path, token, body, headers = {}) {
  const r = await fetch(BASE + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...headers }, body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body) })
  return { status: r.status, json: await r.json().catch(() => null) }
}

const main = async () => {
  /* ── the pieces ── */
  ok(Buffer.concat(unpack(Buffer.from([0x7c, 0x85, 1, 2]))).equals(Buffer.from([0, 0, 0, 1, 0x65, 1, 2])), 'the first piece of a split H.264 unit gets its header back')
  ok(Buffer.concat(unpack(Buffer.from([0x7c, 0x05, 3]))).equals(Buffer.from([3])), 'a middle piece is passed on bare')
  ok(Buffer.concat(unpack(Buffer.from([24, 0, 2, 0x67, 9, 0, 1, 0x68]))).equals(Buffer.from([0, 0, 0, 1, 0x67, 9, 0, 0, 0, 1, 0x68])), 'a bundle is taken apart')
  const got = [], split = jpegSplitter((j) => got.push(j.length))
  for (const b of [[0xff, 0xd8, 1, 0xff], [0xd9, 0xff, 0xd8], [2, 3, 0xff, 0xd9]]) split(Buffer.from(b))
  ok(got.join() === '5,6', 'pictures come out whole however the pipe cuts them', got)
  const px = { width: 4, data: Uint8Array.from({ length: 64 }, (_, i) => (i % 4 === 0 ? 255 : 0)) }, t = sample(px, [0, 0, 4, 4])
  ok(Math.abs(t[1000] - 1) < 1e-6 && t[416 * 416 + 1000] === 0, 'the model gets red, green and blue as separate planes, 0 to 1')
  ok(JSON.stringify(tiles(1280, 720)) === '[[0,0,1280,720],[0,0,720,720],[280,0,720,720],[560,0,720,720]]', 'the picture is looked at whole and in three squares')

  /* ── the watcher ── */
  const rig = (over = {}) => {
    const r = { now: 1e6, see: [], mode: 'pause', paused: 0, log: [], camera: { frame: Buffer.from('x'), frameAt: 0, problem: null } }
    r.w = new Watch({ camera: r.camera, detector: { available: true, look: async () => r.see, unload: async () => {} }, mode: () => r.mode, pause: async () => { r.paused++ }, log: (...a) => r.log.push(a), now: () => r.now, ...over })
    r.look = async (see, job = {}) => { r.now += 10_000; r.camera.frameAt = r.blind ? 0 : r.now; r.see = see; await r.w.tick({ print_stats: { state: 'printing', filename: 'a.gcode', print_duration: 60, ...job } }) }
    return r
  }
  const mess = [{ score: 0.6, box: [0.4, 0.4, 0.6, 0.6] }], part = [{ score: 0.7, box: [0, 0.46, 0.04, 0.53] }]
  let r = rig()
  await r.look(mess); await r.look([]); await r.look([]); await r.look(mess); await r.look([])
  ok(r.paused === 0 && !r.w.state.alarm, 'two bad looks in five do not stop a print')
  await r.look(mess); await r.look(mess)
  ok(r.paused === 1 && r.w.state.alarm.paused && r.log[0][0] === 'alarm' && r.log[0][2] !== undefined, 'three in five pause it, with the picture on the record')
  await r.look(mess); ok(r.paused === 1, 'and it is paused once')
  r.w.dismiss(); for (let i = 0; i < 6; i++) await r.look(mess)
  ok(r.paused === 1, 'told it is fine, it rests'); r.now += 600_000; for (let i = 0; i < 3; i++) await r.look(mess)
  ok(r.paused === 2, 'and after ten minutes it speaks up again')
  await r.look([], { state: 'paused' }); await r.look([])
  ok(r.w.state.alarm === null, 'resuming at the printer counts as "it is fine"')
  r = rig(); await r.look(part, { print_duration: 0 }); for (let i = 0; i < 5; i++) await r.look(part)
  ok(r.paused === 0, 'a machine part it saw before the first plastic is ignored')
  for (let i = 0; i < 3; i++) await r.look([...part, ...mess]); ok(r.paused === 1, 'but a mess elsewhere still counts')
  r = rig(); r.mode = 'warn'; for (let i = 0; i < 4; i++) await r.look(mess); ok(r.paused === 0 && r.log.length === 1 && r.w.state.alarm, 'on "only tell me" it tells once and touches nothing')
  r = rig(); r.mode = 'off'; for (let i = 0; i < 4; i++) await r.look(mess); ok(r.w.state.status === 'off' && !r.log.length, 'switched off, it does nothing')
  r = rig(); r.blind = true; for (let i = 0; i < 9; i++) await r.look(mess)
  ok(r.w.state.status === 'blind' && r.log.length === 1 && r.log[0][0] === 'sight', 'without a fresh picture it says it is blind, once')
  r = rig({ pause: async () => { throw new Error('no') } }); for (let i = 0; i < 3; i++) await r.look(mess)
  ok(r.w.state.alarm && !r.w.state.alarm.paused && /would not pause/.test(r.log[0][1]), 'a pause that failed is never reported as a pause')

  /* ── the server ── */
  const printer = await mockPrinter({ printing: true })
  await boot({ cwd: BACKEND, port: PORT, service: 'extrudos', env: { DB_PATH, JKOS_APP_ID: 'extrudos', JKOS_AUTH_PUBLIC_KEY: publicKey, JKOS_AUTH_ISSUER: 'jkos-auth', PRINTER_HOST: printer.address, PRINTER_CAMERA_PORT: '9', EXTRUDOS_LOOK_MS: '100', DETECTOR_MODEL: '' } })
  ok((await req('GET', '/health')).status === 200, '/health answers without a session')
  for (const [who, token] of Object.entries(OTHERS)) {
    const a = await req('GET', '/api/state', token), b = await req('POST', '/api/do/pause', token, {}), c = await req('GET', '/api/camera.jpg', token)
    ok([a, b, c].every((x) => x.status === 401 || x.status === 403), `${who} cannot look, see or touch`, [a.status, b.status, c.status])
  }
  ok(!printer.log.some(([m]) => m === 'printer.print.pause'), 'and none of that reached the printer')
  const s = await until(async () => { const x = await req('GET', '/api/state', ADMIN); return x.json?.printer?.klippy === 'ready' && x.json.watch.status === 'blind' && x.json })
  ok(s?.printer.status.print_stats.filename === 'gift_dragon.gcode', 'an admin sees the live print')
  ok(s?.watch.mode === 'pause' && s.watch.reason === 'the detector is not installed', 'a server without the model says the print is unwatched', s?.watch)
  ok((await req('GET', '/health')).json?.degraded, 'and so does /health')
  for (const door of ['gcode', 'upload', 'toString', '__proto__', 'files']) ok((await req('POST', `/api/do/${door}`, ADMIN, { arg: 'M112' })).status === 404, `there is no "${door}" action`)
  ok((await req('POST', '/api/do/cancel', ADMIN, 'x=1', { 'Content-Type': 'application/x-www-form-urlencoded' })).status === 415, "another site's form cannot cancel a print")
  ok((await req('POST', '/api/do/nozzle', ADMIN, { arg: 900 })).status === 502 && !printer.log.some(([, p]) => /M104 S900/.test(p?.script)), 'the nozzle limit holds')
  ok((await req('POST', '/api/do/start', ADMIN, { arg: 'desk_hook.gcode' })).status === 502 && !printer.log.some(([m]) => m === 'printer.print.start'), 'a second print cannot be started over a running one')
  ok((await req('POST', '/api/do/pause', ADMIN, {})).status === 200 && printer.log.some(([m]) => m === 'printer.print.pause'), 'an admin can pause')
  ok((await req('POST', '/api/do/watch', ADMIN, { arg: 'sometimes' })).status === 400 && (await req('POST', '/api/do/watch', ADMIN, { arg: 'warn' })).json.watch.mode === 'warn', 'the watcher takes its three settings only')
  ok((await req('GET', '/api/read/inspect?arg=old_lens_cover.gcode', ADMIN)).json?.slot === null, 'a file that never picks a filament slot is recognised')
  const log = (await req('GET', '/api/events', ADMIN)).json
  ok(['Set the watcher to warn', 'Paused the print', 'Set the nozzle to 900°'].every((x) => log.some((l) => l.text === x && l.who === '1')), 'each action is on the record with who asked, refused ones too', log)
  const db = new Database(DB_PATH), change = (sql) => { try { db.prepare(sql).run(); return 'changed' } catch (e) { return e.message } }
  ok(/cannot be changed/.test(change("UPDATE events SET who = '2'")) && /cannot be changed/.test(change('DELETE FROM events')), 'the record cannot be edited or erased, even in the database')
  db.close(); printer.close()
}
main().then(done, crashed)
