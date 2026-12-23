// watch.js — looks at every print while it runs and stops it when it has clearly gone wrong.
//
// One look proves nothing, so trouble means three of the last five. Anything the detector already
// "sees" before the first plastic goes down is a part of the machine, and that spot is ignored.
// It says so when it cannot see: a watcher that is quietly blind is worse than none.
const LOOKS = 5, NEEDED = 3
const REST_MS = 10 * 60_000      // after "keep printing", how long the same print is left alone
const STALE_MS = 15_000, BLIND_MS = 60_000

const overlaps = (a, b) => {
  const w = Math.min(a[2], b[2]) - Math.max(a[0], b[0]), h = Math.min(a[3], b[3]) - Math.max(a[1], b[1])
  const least = Math.min((a[2] - a[0]) * (a[3] - a[1]), (b[2] - b[0]) * (b[3] - b[1]))
  return w > 0 && h > 0 && (w * h) / least > 0.3
}

export class Watch {
  state = { status: 'idle', reason: null, score: 0, lookedAt: null, alarm: null }
  #looks = []; #ignore = []; #job = null; #restUntil = 0; #blindSince = 0; #toldBlind = false; #busy = false; #wasPaused = false

  /** mode() → 'pause' | 'warn' | 'off'. trouble: the score one look must reach. */
  constructor({ camera, detector, mode, pause, log, trouble = 0.25, now = Date.now }) { Object.assign(this, { camera, detector, mode, pause, log, trouble, now }) }

  /** Called on a timer with the printer's own status. */
  async tick(status) {
    const job = status.print_stats ?? {}, printing = job.state === 'printing'
    if (job.state === 'paused' && this.#job) { this.#wasPaused = true; return }   // same print, waiting: the alarm stays up
    if (!printing) {
      if (this.#job) { this.#reset(null); await this.detector.unload() }
      return
    }
    if (this.#job !== job.filename) this.#reset(job.filename)
    if (this.#wasPaused) { this.#wasPaused = false; if (this.state.alarm) this.dismiss() }   // somebody looked and resumed
    if (this.mode() === 'off') { this.#set('off', null); return }
    if (this.#busy) return
    this.#busy = true
    try { await this.#look(!(job.print_duration > 0)) } finally { this.#busy = false }
  }

  async #look(beforePlastic) {
    const at = this.now(), { frame, frameAt, problem } = this.camera
    const blind = !this.detector.available ? 'the detector is not installed' : !frame || at - frameAt > STALE_MS ? problem ?? 'waiting for the camera' : null
    if (blind) return this.#blind(at, blind)
    let found
    try { found = await this.detector.look(frame) } catch (e) { return this.#blind(at, `the detector failed: ${e.message}`) }
    this.#blindSince = 0
    if (this.#toldBlind) { this.#toldBlind = false; this.log('sight', 'Watching again') }
    if (beforePlastic) { for (const f of found) if (!this.#ignore.some((b) => overlaps(b, f.box))) this.#ignore.push(f.box); return this.#set('starting', null) }

    const worst = found.find((f) => !this.#ignore.some((b) => overlaps(b, f.box)))
    this.#looks = [...this.#looks, worst?.score ?? 0].slice(-LOOKS)
    this.#set('watching', null, { score: worst?.score ?? 0, lookedAt: at })
    if (this.state.alarm || at < this.#restUntil || this.#looks.filter((s) => s >= this.trouble).length < NEEDED) return

    const stop = this.mode() === 'pause'
    this.state.alarm = { at, score: worst?.score ?? Math.max(...this.#looks), box: worst?.box ?? null, paused: false }
    const sure = `${Math.round(this.state.alarm.score * 100)}% sure`
    if (!stop) return this.log('alarm', `This looks like a failed print (${sure})`, frame, this.state.alarm.score)
    try { await this.pause(); this.state.alarm.paused = true; this.log('alarm', `Paused: this looks like a failed print (${sure})`, frame, this.state.alarm.score) } catch (e) {
      this.log('alarm', `This looks like a failed print, but the printer would not pause: ${e.message}`, frame, this.state.alarm.score)
    }
  }

  #blind(at, reason) {
    this.#blindSince ||= at
    this.#set('blind', reason)
    if (!this.#toldBlind && at - this.#blindSince >= BLIND_MS) { this.#toldBlind = true; this.log('sight', `Not watching this print: ${reason}`) }
  }

  /** The person looked and says it is fine. */
  dismiss() { this.state = { ...this.state, alarm: null }; this.#looks = []; this.#restUntil = this.now() + REST_MS }

  #set(status, reason, more) { this.state = { ...this.state, status, reason, ...more } }
  #reset(job) {
    this.#job = job; this.#looks = []; this.#ignore = []; this.#restUntil = 0; this.#blindSince = 0; this.#toldBlind = false; this.#wasPaused = false
    this.state = { status: job ? 'starting' : 'idle', reason: null, score: 0, lookedAt: null, alarm: null }
  }
}
