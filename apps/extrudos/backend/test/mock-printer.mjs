// mock-printer.mjs - a pretend K2 speaking the same protocol, so nothing in the tests can move the real one.
import { createServer } from 'node:http'
import { WebSocketServer } from 'ws'

export function mockPrinter({ printing = false } = {}) {
  const log = [], uploads = {}
  const status = {
    webhooks: { state: 'ready', state_message: 'Printer is ready' },
    print_stats: { filename: printing ? 'gift_dragon.gcode' : '', total_duration: printing ? 2100 : 0, print_duration: printing ? 1800 : 0, filament_used: 0, state: printing ? 'printing' : 'standby', message: '' },
    virtual_sdcard: { progress: printing ? 0.42 : 0, layer: printing ? 57 : 0, layer_count: printing ? 133 : 0, is_active: printing },
    extruder: { temperature: printing ? 219.8 : 35.3, target: printing ? 220 : 0, power: 0, can_extrude: printing },
    heater_bed: { temperature: printing ? 55.1 : 38.8, target: printing ? 55 : 0, power: 0 },
    'temperature_sensor chamber_temp': { temperature: 29.2 }, fan_feedback: { fan0_speed: 0, fan1_speed: 12000, fan2_speed: 16000 },
    'output_pin fan0': { value: printing ? 1 : 0 }, 'output_pin LED': { value: 1 },
    box: { filament: 1, state: 'connect', same_material: [['000003', '0ffffff', ['T1C'], 'PETG'], ['001001', '0000000', ['T1D'], 'PLA']],
      T1: { state: 'connect', filament: printing ? 'T1D' : 'None', temperature: '24', dry_and_humidity: '34', color_value: ['-1', '-1', '0ffffff', '0000000'], material_type: ['-1', '-1', '000003', '001001'] } },
    gcode_move: { speed_factor: 1, extrude_factor: 1, homing_origin: [0, 0, 0, 0] },
    toolhead: { homed_axes: printing ? 'xyz' : '', position: [0, 0, 0, 0], axis_maximum: [262, 262, 270, 0] },
  }
  const files = [
    { path: 'gift_dragon.gcode', modified: 1797968610, size: 1798654 }, { path: 'old_lens_cover.gcode', modified: 1793464519, size: 6956732 },
    ...['snowflake_ornament', 'cable_clip_x12', 'desk_hook', 'star_topper'].map((n, i) => ({ path: n + '.gcode', modified: 1797868610 - i * 90000, size: 900000 * (i + 2) }))]
  const text = (n) => uploads[n] ?? (n.startsWith('old') ? ';FLAVOR:Marlin\nSTART_PRINT\nG1 X1\n' : ';FLAVOR:Marlin\nSTART_PRINT\nT3\nG1 X1\n')
  const http = createServer((q, r) => {
    const url = new URL(q.url, 'http://x')
    if (url.pathname === '/server/files/upload') {
      const b = []
      q.on('data', (d) => b.push(d)).on('end', () => {
        const s = Buffer.concat(b).toString('latin1'), name = /filename="([^"]+)"/.exec(s)[1]
        const from = s.indexOf('\r\n\r\n', s.indexOf('filename=')) + 4
        uploads[name] = s.slice(from, s.lastIndexOf('\r\n--'))
        files.unshift({ path: name, modified: Date.now() / 1000, size: uploads[name].length })
        r.end(JSON.stringify({ item: { path: name } }))
        cast('notify_filelist_changed', [{}])
      })
    } else if (url.pathname.startsWith('/server/files/gcodes/')) r.end(text(decodeURIComponent(url.pathname.split('/').pop())))
    else { r.statusCode = 404; r.end() }
  })
  const wss = new WebSocketServer({ server: http })
  const cast = (method, params) => wss.clients.forEach((c) => c.send(JSON.stringify({ jsonrpc: '2.0', method, params })))
  const update = (patch) => { for (const k in patch) Object.assign(status[k], patch[k]); cast('notify_status_update', [patch, 0]) }
  const answer = {
    'server.info': () => ({ klippy_state: 'ready' }), 'printer.objects.list': () => ({ objects: Object.keys(status) }), 'printer.objects.subscribe': () => ({ status }),
    'server.files.list': () => files, 'server.files.metadata': (p) => ({ estimated_time: 4300, layer_count: 133, layer_height: 0.12, filament_total: 3325, filename: p.filename }),
    'server.history.list': () => ({ count: 3, jobs: [['gift_dragon.gcode', 'completed'], ['desk_hook.gcode', 'cancelled'], ['star_topper.gcode', 'completed']].map(([filename, st], i) => ({ job_id: String(i), filename, status: st, start_time: 1797868610 - i * 9e4, print_duration: 3100 - i * 700, filament_used: 4200 })) }),
    'printer.print.start': (p) => { update({ print_stats: { state: 'printing', filename: p.filename }, virtual_sdcard: { progress: 0.01 } }); return 'ok' },
    'printer.print.pause': () => { update({ print_stats: { state: 'paused' } }); return 'ok' }, 'printer.print.resume': () => { update({ print_stats: { state: 'printing' } }); return 'ok' },
    'printer.print.cancel': () => { update({ print_stats: { state: 'cancelled' } }); return 'ok' },
    'printer.gcode.script': (p) => {
      if (p.script === 'BAD') throw new Error('{"code":"key61", "msg":"Unknown command:BAD", "values": ["BAD"]}')
      const m = /^M104 S(\d+)/.exec(p.script); if (m) update({ extruder: { target: Number(m[1]) } })
      cast('notify_gcode_response', ['// ok ' + p.script]); return 'ok'
    },
    'printer.emergency_stop': () => 'ok', 'printer.firmware_restart': () => 'ok',
  }
  wss.on('connection', (c) => c.on('message', (d) => {
    const m = JSON.parse(d)
    log.push([m.method, m.params])
    try { c.send(JSON.stringify({ jsonrpc: '2.0', id: m.id, result: answer[m.method](m.params) })) } catch (e) { c.send(JSON.stringify({ jsonrpc: '2.0', id: m.id, error: { code: 400, message: e.message } })) }
  }))
  return new Promise((ok) => http.listen(0, '127.0.0.1', () => ok({ address: `127.0.0.1:${http.address().port}`, log, uploads, update, drop: () => wss.clients.forEach((c) => c.terminate()), close: () => { wss.clients.forEach((c) => c.terminate()); http.close() } })))
}
