import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Check, TButton } from '@jkos/ui'
import { isPrinting, isReady, printer } from './store'

/** The last look before the printer moves. */
export function StartSheet({ title, children, warning, onStart, onClose }: { title: string; children?: ReactNode; warning?: string | null; onStart: () => Promise<void>; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null), s = printer.use()
  const [clear, setClear] = useState(false), [going, go] = useState(false)
  useEffect(() => { ref.current?.showModal() }, [])
  const blocked = !isReady(s) ? 'The printer is not ready.' : isPrinting(s) ? 'The printer is already printing.' : null
  return (
    <dialog ref={ref} className="jk-sheet start" onClose={onClose} aria-label={title}>
      <h2>{title}</h2>
      {children}
      {(blocked ?? warning) && <p className="warn">{blocked ?? warning}</p>}
      <label className="line left-line"><Check checked={clear} onChange={setClear} />The plate is empty, clean and fitted</label>
      <div className="row end"><TButton quiet onClick={() => ref.current?.close()}>Not yet</TButton>
        <TButton className="go" disabled={!clear || !!blocked || going} onClick={async () => { go(true); await onStart(); ref.current?.close() }}>{going ? 'Starting\u2026' : 'Start print'}</TButton></div>
    </dialog>
  )
}
