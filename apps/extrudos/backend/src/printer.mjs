// printer.mjs - the link to the printer: Moonraker's standard JSON-RPC websocket plus its file API.
import { EventEmitter } from 'node:events'
import { networkInterfaces } from 'node:os'

const OBJECTS = {
  webhooks: null, print_stats: null, virtual_sdcard: ['progress', 'layer', 'layer_count', 'is_active'], display_status: null,
  extruder: ['temperature', 'target', 'power', 'can_extrude'], heater_bed: null, 'temperature_sensor chamber_temp': ['temperature'],
  fan_feedback: null, 'output_pin fan0': null, 'output_pin LED': null, box: null, 'filament_switch_sensor filament_sensor': null,
  gcode_move: ['speed_factor', 'extrude_factor', 'homing_origin'], toolhead: ['homed_axes', 'position', 'axis_maximum'], pause_resume: null, idle_timeout: ['state'],
}

/** host or host:port, nothing else: this string ends up inside URLs. */
export function parseHost(text) {
  const m = /^(?:https?:\/\/)?([A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?)(?::(\d{1,5}))?\/?$/.exec(String(text).trim())
  if (!m) throw new Error('That is not a printer address. Use something like 192.168.1.50')
  return { host: m[1], port: m[2] ? Number(m[2]) : 7125 }
}

const ipv4 = (s) => s.split('.').reduce((n, b) => n * 256 + Number(b), 0)
/** This computer's address on the printer's network. Chromium hides it behind a .local name the printer cannot look up. */
export function localAddressFor(host, nets = networkInterfaces()) {
  const all = Object.values(nets).flat().filter((n) => n.family === 'IPv4' && !n.internal)
  if (/^[\d.]+$/.test(host)) {
    const same = all.find((n) => ((ipv4(n.address) & ipv4(n.netmask)) >>> 0) === ((ipv4(host) & ipv4(n.netmask)) >>> 0))
    if (same) return same.address
  }
  return all[0]?.address
}
export const revealAddress = (sdp, ip) => (ip ? sdp.replace(/[0-9a-f-]{36}\.local/g, ip) : sdp)

export class Printer extends EventEmitter {
  #ws; #id = 0; #waiting = new Map(); #retry; #generation = 0
  /** Node 20 has no WebSocket of its own; the server passes one in. */
  constructor({ WebSocket: ws = globalThis.WebSocket, cameraPort = 8000 } = {}) { super(); this.WebSocket = ws; this.cameraPort = cameraPort }

  state = { connected: false, klippy: 'offline', message: '', status: {} }

  connect(address) {
    this.close()
    const { host, port } = parseHost(address)
    this.host = host
    this.base = `http://${host}:${port}`
    this.#open(++this.#generation, 1000)
  }

  close() {
    this.#generation++
    clearTimeout(this.#retry)
    this.#ws?.close()
    this.#ws = undefined
    this.#drop('Disconnected')
  }

  #drop(why) {
    for (const { reject } of this.#waiting.values()) reject(new Error(why))
    this.#waiting.clear()
    this.#set({ connected: false, klippy: 'offline', message: why })
  }

  #set(patch) { this.state = { ...this.state, ...patch }; this.emit('state', this.state) }

  #open(gen, wait) {
    const ws = new this.WebSocket(this.base.replace('http', 'ws') + '/websocket')
    this.#ws = ws
    const live = () => gen === this.#generation
    ws.onopen = () => { if (live()) { wait = 1000; this.#sync().catch((e) => live() && this.#set({ message: e.message })) } }
    ws.onmessage = (m) => { if (live()) this.#receive(JSON.parse(m.data)) }
    ws.onerror = () => {}
    ws.onclose = () => {
      if (!live()) return
      this.#drop('Can\u2019t reach the printer. Is it switched on?')
      this.#retry = setTimeout(() => live() && this.#open(gen, Math.min(wait * 2, 15000)), wait)
    }
  }

  async #sync() {
    const info = await this.call('server.info')
    if (info.klippy_state !== 'ready') {
      this.#set({ connected: true, klippy: info.klippy_state, message: 'The printer\u2019s firmware is not ready' })
      return
    }
    const { objects } = await this.call('printer.objects.list')
    const want = Object.fromEntries(Object.entries(OBJECTS).filter(([k]) => objects.includes(k)))
    const { status } = await this.call('printer.objects.subscribe', { objects: want })
    this.#set({ connected: true, klippy: 'ready', message: '', status })
  }

  #receive(m) {
    if (m.id !== undefined) {
      const w = this.#waiting.get(m.id)
      this.#waiting.delete(m.id)
      if (m.error) w?.reject(new Error(cleanError(m.error.message)))
      else w?.resolve(m.result)
      return
    }
    if (m.method === 'notify_status_update') {
      const status = { ...this.state.status }
      for (const [k, v] of Object.entries(m.params[0])) status[k] = { ...status[k], ...v }
      this.#set({ status })
    } else if (m.method === 'notify_gcode_response') this.emit('line', m.params[0])
    else if (m.method === 'notify_klippy_ready') this.#sync().catch(() => {})
    else if (m.method === 'notify_klippy_shutdown') this.#set({ klippy: 'shutdown', message: 'The printer has shut itself down' })
    else if (m.method === 'notify_klippy_disconnected') this.#set({ klippy: 'disconnected', message: 'The printer\u2019s firmware is restarting' })
    else if (m.method === 'notify_filelist_changed') this.emit('files')
  }

  /** No timeout on purpose: a G-code script answers only when the move or heat-up has finished. */
  call(method, params = {}) {
    if (this.#ws?.readyState !== 1) return Promise.reject(new Error('The printer is not connected'))
    const id = ++this.#id
    return new Promise((resolve, reject) => {
      this.#waiting.set(id, { resolve, reject })
      this.#ws.send(JSON.stringify({ jsonrpc: '2.0', method, params, id }))
    })
  }

  /** What a window may ask for, by name. Both the desktop app and the server serve this list and no other. */
  actions = {
    pause: () => this.call('printer.print.pause'),
    resume: () => this.call('printer.print.resume'),
    cancel: () => this.call('printer.print.cancel'),
    estop: () => this.call('printer.emergency_stop'),
    restart: () => this.call('printer.firmware_restart'),
    start: async (name) => { this.idle(); return this.call('printer.print.start', { filename: String(name) }) },
    nozzle: async (t) => this.gcode(`M104 S${num(t, 0, 300)}`),
    bed: async (t) => this.gcode(`M140 S${num(t, 0, 110)}`),
    fan: async (p) => this.gcode(`M106 P0 S${Math.round(num(p, 0, 100) * 2.55)}`),
    light: async (on) => this.gcode(`SET_PIN PIN=LED VALUE=${on ? 1 : 0}`),
    speed: async (p) => this.gcode(`M220 S${num(p, 10, 200)}`),
    flow: async (p) => this.gcode(`M221 S${num(p, 50, 150)}`),
    nudge: async (mm) => this.gcode(`SET_GCODE_OFFSET Z_ADJUST=${num(mm, -0.05, 0.05)} MOVE=${this.state.status.toolhead?.homed_axes?.includes('z') ? 1 : 0}`),
    files: () => this.call('server.files.list', { root: 'gcodes' }),
    history: () => this.call('server.history.list', { limit: 50, order: 'desc' }),
    inspect: (name) => this.inspect(String(name)),
  }

  idle() { if (['printing', 'paused'].includes(this.state.status.print_stats?.state)) throw new Error('The printer is already printing') }

  gcode(script) { return this.call('printer.gcode.script', { script }) }

  async upload(name, data) {
    const form = new FormData()
    form.append('root', 'gcodes')
    form.append('file', new Blob([data]), name)
    const r = await fetch(this.base + '/server/files/upload', { method: 'POST', body: form })
    if (!r.ok) throw new Error(`The printer refused the file (${r.status})`)
    return (await r.json()).item?.path ?? name
  }

  /** What a stored file will do about filament, read from its start code. */
  async inspect(name) {
    const url = this.base + '/server/files/gcodes/' + name.split('/').map(encodeURIComponent).join('/')
    const [head, meta] = await Promise.all([
      fetch(url, { headers: { Range: 'bytes=0-32767' } }).then(async (r) => {
        if (!r.ok) throw new Error('The printer no longer has that file')
        const reader = r.body.getReader(), dec = new TextDecoder()
        let text = ''
        while (text.length < 32768) { const { done, value } = await reader.read(); if (done) break; text += dec.decode(value, { stream: true }) }
        await reader.cancel().catch(() => {})
        return text
      }),
      this.call('server.files.metadata', { filename: name }).catch(() => ({})),
    ])
    const slot = /^T([0-3])\s*(?:;.*)?$/m.exec(head)
    return { slot: slot ? Number(slot[1]) : null, meta }
  }

  /** WebRTC handshake with the K2's own camera service. */
  async camera(sdp) {
    const offer = revealAddress(sdp, localAddressFor(this.host))
    const r = await fetch(`http://${this.host}:${this.cameraPort}/call/webrtc_local`, {
      method: 'POST', signal: AbortSignal.timeout(10000), headers: { 'Content-Type': 'plain/text' },
      body: Buffer.from(JSON.stringify({ type: 'offer', sdp: offer })).toString('base64'),
    }).catch(() => { throw new Error('no answer, trying again') })
    if (!r.ok) throw new Error(`Camera answered ${r.status}`)
    return JSON.parse(Buffer.from(await r.text(), 'base64').toString()).sdp
  }
}

const num = (v, lo, hi) => { const n = typeof v === 'boolean' || v === '' || v == null ? NaN : Number(v); if (!Number.isFinite(n) || n < lo || n > hi) throw new Error(`Use a number from ${lo} to ${hi}`); return n }

/** Klipper wraps messages in a printed dict; Creality adds a code. Keep only the sentence. */
export function cleanError(text) {
  const m = /['"]msg['"]\s*:\s*['"](.+?)['"]\s*[,}]/.exec(text) ?? /['"]message['"]\s*:\s*['"](.+?)['"]\s*[,}]/.exec(text)
  return (m ? m[1] : String(text)).replace(/\\n/g, ' ').trim()
}
