import { useEffect, useState, type ReactNode } from 'react'
import { Bar, Lab, NumField, Sheet, Slider, Switch, TButton } from '@jkos/ui'
import { call, why } from './bridge'
import { bays, clock, isPrinting, isReady, printer, say, vars } from './store'

export const act = (name: string, arg?: unknown, done?: string) => call(name, arg).then(() => { if (done) say(done) }, (e) => say(why(e), true))

/** Two presses for anything that cannot be taken back. */
export function Sure({ children, ask, onSure, disabled, className }: { children: ReactNode; ask: string; onSure: () => void; disabled?: boolean; className?: string }) {
  const [armed, arm] = useState(false)
  useEffect(() => { if (!armed) return; const t = setTimeout(() => arm(false), 4000); return () => clearTimeout(t) }, [armed])
  return <TButton className={[className, armed && 'armed'].filter(Boolean).join(' ')} disabled={disabled} onClick={() => { if (armed) onSure(); arm(!armed) }}>{armed ? ask : children}</TButton>
}

function Heat({ name, now, target, max, onSet, disabled }: { name: string; now?: number; target?: number; max: number; onSet: (t: number) => void; disabled: boolean }) {
  const [text, setText] = useState('')
  return (
    <form className="heat" onSubmit={(e) => { e.preventDefault(); onSet(Number(text)); setText('') }}>
      <span>{name}</span>
      <b className="jk-seg">{now === undefined ? '--' : Math.round(now)}°</b>
      <span className="hint">{!target ? 'off' : Math.abs((now ?? 0) - target) < 3 ? 'steady' : `to ${Math.round(target)}°`}</span>
      <NumField size="sm" aria-label={`${name} target`} placeholder="Set °C" min={0} max={max} value={text} disabled={disabled} onChange={(e) => setText(e.target.value)} />
      <TButton type="submit" disabled={disabled || text === ''}>Set</TButton>
      <TButton quiet disabled={disabled || !target} onClick={() => onSet(0)}>Off</TButton>
    </form>
  )
}

function Dial({ name, value, unit = '%', min, max, step = 5, disabled, onCommit }: { name: string; value: number; unit?: string; min: number; max: number; step?: number; disabled: boolean; onCommit: (v: number) => void }) {
  const [held, hold] = useState<number | null>(null)
  // Let go of the dragged value once the printer reports it, or after a moment if it never does
  useEffect(() => { if (held === null) return; const t = setTimeout(() => hold(null), 3000); return () => clearTimeout(t) }, [held])
  const v = held ?? value
  return <label className="dial"><span>{name}</span><Slider min={min} max={max} step={step} value={v} disabled={disabled} onChange={hold} onCommit={(n) => { if (held !== null && n !== value) onCommit(n) }} /><output>{Math.round(v)}{unit}</output></label>
}

/** `camera` and `watch` come from the shell: how the picture travels, and whether anyone is watching, differ. */
export function PrinterView({ camera, watch }: { camera: ReactNode; watch?: ReactNode }) {
  const s = printer.use(), st = s.status, off = !isReady(s), busy = isPrinting(s)
  const job = st.print_stats ?? {}, p = st.virtual_sdcard?.progress ?? 0
  const [meta, setMeta] = useState<any>(null)
  useEffect(() => { setMeta(null); if (busy && job.filename) call('printer.inspect', job.filename).then((r) => setMeta(r.meta), () => {}) }, [busy, job.filename])
  const est = meta?.estimated_time, spent = job.print_duration ?? 0
  const left = p > 0.05 ? (spent * (1 - p)) / p : est ? est - spent : null
  const layers = st.virtual_sdcard?.layer_count || meta?.layer_count
  const z = st.gcode_move?.homing_origin?.[2] ?? 0
  const cfs = bays(s)
  return (
    <div className="page printer">
      <div className="left">
        {camera}
        <section className="job">
          {off ? <><h1>{s.connected ? 'The printer needs a restart' : 'Looking for the printer'}</h1><p>{s.message}</p>{s.connected && <TButton onClick={() => act('printer.restart')}>Restart firmware</TButton>}</>
            : busy ? <>
              <h1>{String(job.filename).replace(/\.gcode$/, '')}</h1>
              <div className="big"><b className="jk-seg">{Math.round(p * 100)}%</b><span>{job.state === 'paused' ? 'Paused' : left === null ? 'Working out the time left' : `${clock(left)} left`}{layers ? `, layer ${st.virtual_sdcard?.layer ?? 0} of ${layers}` : ''}</span></div>
              <Bar value={p} height={7} />
              <div className="row">
                {job.state === 'paused' ? <TButton onClick={() => act('printer.resume')}>Resume</TButton> : <TButton onClick={() => act('printer.pause')}>Pause</TButton>}
                <Sure ask="Press again to cancel the print" onSure={() => act('printer.cancel')}>Cancel print</Sure>
              </div></>
            : <><h1>{job.state === 'complete' ? 'Print finished' : job.state === 'error' ? 'The last print failed' : 'Ready to print'}</h1><p>{job.state === 'error' ? job.message : job.filename ? `Last file: ${job.filename}` : 'Slice a model or pick a file.'}</p></>}
        </section>
      </div>
      <div className="right">
        {watch}
        <Sheet className="pad stack">
          <Lab>Heat</Lab>
          <Heat name="Nozzle" now={st.extruder?.temperature} target={st.extruder?.target} max={300} disabled={off} onSet={(t) => act('printer.nozzle', t)} />
          <Heat name="Plate" now={st.heater_bed?.temperature} target={st.heater_bed?.target} max={110} disabled={off} onSet={(t) => act('printer.bed', t)} />
          <p className="hint">Chamber {st['temperature_sensor chamber_temp'] ? Math.round(st['temperature_sensor chamber_temp'].temperature) + '°' : '--'}</p>
        </Sheet>
        <Sheet className="pad stack">
          <Lab>Filament box</Lab>
          {cfs.length ? <div className="bays">{cfs.map((b) => (
            <div key={b.letter} className="bay"><span className="spool" style={vars(b.color ? { '--spool': b.color } : {})} data-empty={!b.color || undefined} /><b>{b.letter}</b><span>{b.material ?? 'Empty'}</span>{b.loaded && <span className="hint">in use</span>}</div>
          ))}</div> : <p className="hint">Not connected</p>}
          {cfs.length > 0 && <p className="hint">{st.box.T1.temperature}° and {st.box.T1.dry_and_humidity}% humidity inside</p>}
        </Sheet>
        <Sheet className="pad stack">
          <Lab>Adjust</Lab>
          <div className="line"><span>Nozzle height <output>{z > 0 ? '+' : ''}{z.toFixed(2)} mm</output></span>
            <span className="row"><TButton disabled={off} onClick={() => act('printer.nudge', -0.02)} title="0.02 mm closer to the plate">Closer</TButton><TButton disabled={off} onClick={() => act('printer.nudge', 0.02)} title="0.02 mm away from the plate">Further</TButton></span></div>
          <Dial name="Speed" min={50} max={150} value={(st.gcode_move?.speed_factor ?? 1) * 100} disabled={off} onCommit={(v) => act('printer.speed', v)} />
          <Dial name="Flow" min={80} max={120} step={1} value={(st.gcode_move?.extrude_factor ?? 1) * 100} disabled={off} onCommit={(v) => act('printer.flow', v)} />
          <Dial name="Part fan" min={0} max={100} value={(st['output_pin fan0']?.value ?? 0) * 100} disabled={off} onCommit={(v) => act('printer.fan', v)} />
          <div className="line"><span>Light</span><Switch aria-label="Light" checked={(st['output_pin LED']?.value ?? 0) > 0} disabled={off} onChange={(on) => act('printer.light', on)} /></div>
        </Sheet>
        <Sure className="estop" ask="Press again: stops dead, print is lost" disabled={!s.connected} onSure={() => act('printer.estop')}>Emergency stop</Sure>
      </div>
    </div>
  )
}
