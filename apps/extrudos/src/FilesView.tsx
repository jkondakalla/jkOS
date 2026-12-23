import { useEffect, useMemo, useState } from 'react'
import { EmptyState, Lab, SearchField, TButton } from '@jkos/ui'
import { call, why } from './bridge'
import { bays, clock, filesChanged, isReady, printer, say } from './store'
import { StartSheet } from './StartSheet'

const day = (t: number) => new Date(t * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' })
const RESULT: Record<string, string> = { completed: 'Finished', cancelled: 'Cancelled', in_progress: 'Printing now', klippy_shutdown: 'Printer shut down', error: 'Failed' }

export function FilesView({ onPrinting }: { onPrinting: () => void }) {
  const s = printer.use(), changed = filesChanged.use(), ready = isReady(s)
  const [files, setFiles] = useState<any[] | null>(null), [jobs, setJobs] = useState<any[]>([]), [find, setFind] = useState('')
  const [pick, setPick] = useState<{ path: string; slot: number | null; meta: any } | null>(null)
  useEffect(() => {
    if (!ready) return
    call('printer.files').then(setFiles, (e) => say(why(e), true))
    call('printer.history').then((h) => setJobs(h.jobs), () => {})
  }, [ready, changed])
  const shown = useMemo(() => (files ?? []).filter((f) => f.path.toLowerCase().includes(find.toLowerCase())).sort((a, b) => b.modified - a.modified), [files, find])
  const bay = pick?.slot != null ? bays(s)[pick.slot] : null
  const warning = !pick ? null : pick.slot === null ? 'This file never picks a filament box slot, so it only works with filament already loaded by hand. Slice the model again here to fix that.' : bay && !bay.material ? `This file uses slot ${bay.letter}, which is empty.` : null
  return (
    <div className="page files">
      <section>
        <div className="line"><Lab>On the printer</Lab><SearchField size="sm" placeholder="Find a file" aria-label="Find a file" value={find} onChange={(e) => setFind(e.target.value)} /></div>
        {!shown.length ? <EmptyState line={!ready ? 'The printer is not connected.' : files === null ? 'Reading the files\u2026' : find ? 'Nothing by that name.' : 'No files yet.'} /> :
          <ul className="rows">{shown.map((f) => <li key={f.path}><span className="name">{f.path.replace(/\.gcode$/, '')}</span><span className="hint">{day(f.modified)}</span>
            <TButton onClick={() => call('printer.inspect', f.path).then((r) => setPick({ path: f.path, ...r }), (e) => say(why(e), true))}>Print</TButton></li>)}</ul>}
      </section>
      <section>
        <Lab>Past prints</Lab>
        <ul className="rows">{jobs.map((j) => <li key={j.job_id}><span className="name">{j.filename.replace(/\.gcode$/, '')}</span><span className="hint">{day(j.start_time)}, {clock(j.print_duration)}</span><span className={'result ' + j.status}>{RESULT[j.status] ?? j.status}</span></li>)}</ul>
      </section>
      {pick && <StartSheet title={pick.path.replace(/\.gcode$/, '')} warning={warning} onClose={() => setPick(null)} onStart={() => call('printer.start', pick.path).then(onPrinting, (e) => say(why(e), true))}>
        <p>{[pick.meta.estimated_time && `About ${clock(pick.meta.estimated_time)}`, bay?.material && `slot ${bay.letter}, ${bay.material}`].filter(Boolean).join(', ')}</p>
      </StartSheet>}
    </div>
  )
}
