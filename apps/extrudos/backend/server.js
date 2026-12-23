// ExtrudOS on the server — the K2 from anywhere, and something watching it when nobody is.
//
// Only an admin may see or touch it: this heats metal to 300 °C in a house. There is no raw G-code
// door here (the desktop app on the home network has one), and every action is written down with
// who did it. The printer has no login of its own, so this process is the only way in from outside.
import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import express from 'express'
import cookieParser from 'cookie-parser'
import WebSocket from 'ws'
import { Printer } from './src/printer.mjs'
import { Camera } from './src/camera.js'
import { Detector } from './src/detector.js'
import { Watch } from './src/watch.js'
import { openDb } from './src/db.js'

const require = createRequire(import.meta.url)
const { weaveAuth, weaveWriteGate, healthHandler, serveSpa } = require('@jkos/weave/server')
const { resolveIssuer } = require('@jkos/auth-middleware')
const HERE = dirname(fileURLToPath(import.meta.url))
const PORT = process.env.PORT || 3013
const LOOK_MS = Number(process.env.EXTRUDOS_LOOK_MS) || 10_000
const MODES = ['pause', 'warn', 'off']

const db = openDb(process.env.DB_PATH || join(HERE, 'extrudos.db'))
const printer = new Printer({ WebSocket, cameraPort: Number(process.env.PRINTER_CAMERA_PORT) || 8000 })
const status = () => printer.state.status
const printName = () => status().print_stats?.filename || null
const camera = new Camera((sdp) => printer.camera(sdp))
const detector = new Detector(process.env.DETECTOR_MODEL)
const watch = new Watch({
  camera, detector, mode: () => db.get('watch', 'pause'),
  pause: () => printer.call('printer.print.pause'),
  log: (kind, text, picture, score) => { console.log(`[watch] ${text}`); db.log({ who: 'watcher', kind, text, print: printName(), score, picture }) },
})
if (process.env.PRINTER_HOST) printer.connect(process.env.PRINTER_HOST)

/* The camera runs while a print does, and for a little while after somebody last looked. */
let viewedAt = 0
setInterval(() => {
  const job = status().print_stats?.state
  camera.want(printer.state.connected && ((job === 'printing' && db.get('watch', 'pause') !== 'off') || Date.now() - viewedAt < 15_000))
}, 1000).unref()
setInterval(() => { if (printer.state.connected) watch.tick(status()).catch((e) => console.error('[watch]', e)) }, LOOK_MS).unref()

const app = express()
app.set('trust proxy', 1)
app.disable('x-powered-by')
app.use(cookieParser())
app.get('/health', healthHandler('extrudos', async () => {
  const s = watch.state.status
  return !process.env.PRINTER_HOST ? { degraded: 'no printer address set' } : s === 'blind' ? { degraded: 'a print is running unwatched' } : {}
}))

const refuse = (res, code, error, tag) => res.status(code).json({ error, code: tag })
app.use('/api', weaveAuth({ publicKey: (process.env.JKOS_AUTH_PUBLIC_KEY || '').trim(), jwksUri: (process.env.JKOS_AUTH_JWKS_URI || '').trim(), issuer: resolveIssuer() }))
app.use('/api', (req, res, next) => (req.user?.role === 'admin' && req.user.typ !== 'service' ? next() : refuse(res, 403, 'Only an admin can use the printer.', 'FORBIDDEN')))
app.use('/api', weaveWriteGate({ scope: 'extrudos:write' }))

const snapshot = () => ({ printer: { ...printer.state, status: status() }, watch: { ...watch.state, mode: db.get('watch', 'pause') } })
app.get('/api/state', (_req, res) => res.json(snapshot()))
app.get('/api/camera.jpg', (_req, res) => {
  viewedAt = Date.now()
  res.set('Cache-Control', 'no-store')
  if (!camera.frame) return refuse(res, 503, camera.problem ?? 'Starting the camera', 'NO_PICTURE')
  res.type('jpeg').send(camera.frame)
})
app.get('/api/events', (_req, res) => res.json(db.events(100)))
app.get('/api/events/:id/picture.jpg', (req, res) => {
  const picture = db.picture(Number(req.params.id))
  if (!picture) return refuse(res, 404, 'No picture', 'NOT_FOUND')
  res.set('Cache-Control', 'private, max-age=86400').type('jpeg').send(picture)
})

/* Reading is free; doing is listed here, one line each, with the words that go in the record. */
const READS = ['files', 'history', 'inspect']
const DOES = {
  pause: () => 'Paused the print', resume: () => 'Resumed the print', cancel: () => 'Cancelled the print', estop: () => 'Emergency stop', restart: () => 'Restarted the firmware',
  start: (a) => `Started ${a}`, nozzle: (a) => `Set the nozzle to ${a}°`, bed: (a) => `Set the plate to ${a}°`, fan: (a) => `Set the part fan to ${a}%`, light: (a) => `Light ${a ? 'on' : 'off'}`,
  speed: (a) => `Set the speed to ${a}%`, flow: (a) => `Set the flow to ${a}%`, nudge: (a) => `Moved the nozzle height by ${a} mm`,
}
app.get('/api/read/:name', async (req, res, next) => {
  if (!READS.includes(req.params.name)) return next()
  try { res.json(await printer.actions[req.params.name](req.query.arg)) } catch (e) { refuse(res, 502, e.message, 'PRINTER') }
})
// A form on another site can post without asking the browser first, but not as JSON.
app.use('/api', (req, res, next) => (req.method === 'GET' || req.is('application/json') ? next() : refuse(res, 415, 'Send JSON.', 'INVALID_INPUT')), express.json({ limit: '4kb' }))
app.post('/api/do/:name', async (req, res, next) => {
  const { name } = req.params, arg = req.body?.arg, who = String(req.user.sub)
  if (name === 'watch' || name === 'dismiss') {
    if (name === 'watch' && !MODES.includes(arg)) return refuse(res, 400, `watch must be one of: ${MODES.join(', ')}`, 'INVALID_INPUT')
    if (name === 'watch') db.set('watch', arg)
    else watch.dismiss()
    db.log({ who, kind: 'action', text: name === 'watch' ? `Set the watcher to ${arg}` : 'Told the watcher the print is fine', print: printName() })
    return res.json(snapshot())
  }
  if (!Object.hasOwn(DOES, name)) return next()
  if (arg !== undefined && !['string', 'number', 'boolean'].includes(typeof arg)) return refuse(res, 400, 'Bad value', 'INVALID_INPUT')
  // Written before it happens, so a crash halfway still leaves the name of who asked
  db.log({ who, kind: 'action', text: DOES[name](String(arg ?? '').slice(0, 200) && arg), print: printName() })
  try { await printer.actions[name](arg); res.json({ ok: true }) } catch (e) {
    db.log({ who, kind: 'refused', text: `The printer refused: ${e.message}`.slice(0, 300), print: printName() })
    refuse(res, 502, e.message, 'PRINTER')
  }
})
app.all('/api/*', (_req, res) => refuse(res, 404, 'Not found', 'NOT_FOUND'))
app.use((err, _req, res, next) => (err.type?.startsWith('entity.') ? refuse(res, 400, 'The body is not JSON.', 'INVALID_INPUT') : next(err)))
serveSpa(app, process.env.STATIC_DIR || join(HERE, '..', 'dist'), { express })

app.listen(PORT, () => console.log(`ExtrudOS on :${PORT}, printer ${process.env.PRINTER_HOST || '(PRINTER_HOST is not set)'}, detector ${detector.available ? 'ready' : 'missing'}`))
