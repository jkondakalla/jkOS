import { useEffect, useState } from 'react'
import { Lab, SelectField, Sheet, TButton } from '@jkos/ui'
import { authFetch } from '@jkos/auth-client'
import { pictureUrl, type WatchState } from './http'
import { act, Sure } from './PrinterView'
import { vars } from './store'

/** The camera as the server last saw it, twice a second. The same pictures the watcher looks at. */
export function Picture({ on, box }: { on: boolean; box?: number[] | null }) {
  const [src, setSrc] = useState<string | null>(null), [note, setNote] = useState('Starting the camera')
  useEffect(() => {
    if (!on) { setSrc(null); setNote('No camera while the printer is offline'); return }
    let stop = false, timer = 0, url = ''
    const next = async () => {
      if (!document.hidden) {
        try {
          const r = await authFetch(pictureUrl('camera.jpg'))
          if (!r.ok) throw new Error((await r.json().catch(() => null))?.error ?? 'No picture')
          const fresh = URL.createObjectURL(await r.blob())
          if (stop) return URL.revokeObjectURL(fresh)
          setSrc(fresh); URL.revokeObjectURL(url); url = fresh
        } catch (e) { if (stop) return; setSrc(null); setNote((e as Error).message) }
      }
      timer = window.setTimeout(next, 500)
    }
    next()
    return () => { stop = true; clearTimeout(timer); URL.revokeObjectURL(url) }
  }, [on])
  return (
    <div className="screen camera">
      {src ? <img src={src} alt="Inside the printer, live" /> : <Lab className="over" role="status">{note}</Lab>}
      {src && box && <span className="spot" style={vars({ '--x': box[0], '--y': box[1], '--w': box[2] - box[0], '--h': box[3] - box[1] })} />}
    </div>
  )
}

const SAYS = { idle: 'Starts with the next print', starting: 'Getting its bearings', watching: 'Watching this print', blind: 'Not watching', off: 'Switched off' }

export function Watcher({ watch }: { watch: WatchState }) {
  const { alarm, status } = watch
  return (
    <Sheet className={'pad stack watcher' + (alarm ? ' alarmed' : '')} role={alarm ? 'alert' : undefined}>
      <Lab>Fail detection</Lab>
      {alarm ? <>
        <h2>{alarm.paused ? 'Paused: this looks like a failed print' : 'This looks like a failed print'}</h2>
        <p>Look at the picture. The detector is {Math.round(alarm.score * 100)}% sure.</p>
        <div className="row"><TButton onClick={() => { act('printer.dismiss'); if (alarm.paused) act('printer.resume') }}>It is fine, keep printing</TButton><Sure ask="Press again to cancel the print" onSure={() => { act('printer.dismiss'); act('printer.cancel') }}>Cancel print</Sure></div>
      </> : <p>{SAYS[status]}{status === 'blind' && watch.reason ? `: ${watch.reason}` : ''}{status === 'watching' && watch.score >= 0.15 ? `, ${Math.round(watch.score * 100)}% suspicious` : ''}</p>}
      <label className="line">When a print fails<SelectField size="sm" value={watch.mode} onChange={(e) => act('printer.watch', e.target.value)}><option value="pause">Pause it</option><option value="warn">Only tell me here</option><option value="off">Do not watch</option></SelectField></label>
    </Sheet>
  )
}
