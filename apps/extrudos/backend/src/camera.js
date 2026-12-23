// camera.js — the K2's camera as a stream of JPEGs. The printer only offers WebRTC, so this is a
// small WebRTC client: H.264 packets in, ffmpeg turns them into two pictures a second.
import { spawn } from 'node:child_process'
import { EventEmitter } from 'node:events'
import { RTCPeerConnection, RTCRtpCodecParameters } from 'werift'

const START = Buffer.from([0, 0, 0, 1])
const RETRY_MS = 5000, STALL_MS = 12000
const H264 = () => new RTCRtpCodecParameters({
  mimeType: 'video/H264', clockRate: 90000, payloadType: 96, rtcpFeedback: [{ type: 'nack' }, { type: 'nack', parameter: 'pli' }],
  parameters: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f',
})

/** RTP payloads → H.264 as a file would hold it (RFC 6184: single units, STAP-A and FU-A). */
export function unpack(p) {
  const type = p[0] & 31
  if (type === 28) return p[1] & 0x80 ? [START, Buffer.from([(p[0] & 0xe0) | (p[1] & 31)]), p.subarray(2)] : [p.subarray(2)]
  if (type === 24) {
    const out = []
    for (let i = 1; i + 2 < p.length;) { const n = p.readUInt16BE(i); out.push(START, p.subarray(i + 2, i + 2 + n)); i += 2 + n }
    return out
  }
  return type > 0 && type < 24 ? [START, p] : []
}

/** Whole JPEGs out of ffmpeg's output, whatever way the pipe cut it. */
export function jpegSplitter(onJpeg) {
  let buf = Buffer.alloc(0)
  return (chunk) => {
    buf = Buffer.concat([buf, chunk])
    for (let end; (end = buf.indexOf(Buffer.from([0xff, 0xd9]))) >= 0;) { onJpeg(Buffer.from(buf.subarray(0, end + 2))); buf = buf.subarray(end + 2) }
  }
}

export class Camera extends EventEmitter {
  frame = null
  frameAt = 0
  problem = null
  #on = false; #stop = null; #timer

  constructor(exchange) { super(); this.exchange = exchange }

  /** Asked for by whoever needs pictures; with nobody asking, nothing runs. */
  want(on) {
    if (on === this.#on) return
    this.#on = on
    if (on) this.#open()
    else { clearTimeout(this.#timer); this.#stop?.(); this.#stop = null; this.frame = null; this.problem = null }
  }

  async #open() {
    const pc = new RTCPeerConnection({ iceServers: [], codecs: { audio: [], video: [H264()] } })
    const ff = spawn('ffmpeg', ['-loglevel', 'error', '-fflags', 'nobuffer', '-use_wallclock_as_timestamps', '1', '-f', 'h264', '-i', 'pipe:0', '-vf', 'fps=2', '-q:v', '5', '-f', 'image2pipe', '-c:v', 'mjpeg', 'pipe:1'], { stdio: ['pipe', 'pipe', 'ignore'] })
    let over = false, stall
    const finish = (why) => {
      if (over) return
      over = true
      clearTimeout(stall)
      ff.kill('SIGKILL')
      pc.close().catch(() => {})
      if (this.#on) { this.problem = why; this.#timer = setTimeout(() => this.#on && this.#open(), RETRY_MS) }
    }
    this.#stop = () => finish('stopped')
    const alive = () => { clearTimeout(stall); stall = setTimeout(() => finish('the picture stopped'), STALL_MS) }
    alive()
    ff.on('error', () => finish('ffmpeg is missing'))
    ff.on('exit', () => finish('the picture could not be read'))
    ff.stdin.on('error', () => {})
    ff.stdout.on('data', jpegSplitter((jpeg) => { if (over) return; alive(); this.frame = jpeg; this.frameAt = Date.now(); this.problem = null; this.emit('frame') }))
    pc.connectionStateChange.subscribe((s) => { if (s === 'failed' || s === 'disconnected') finish('the camera dropped out') })
    pc.onTrack.subscribe((t) => t.onReceiveRtp.subscribe((rtp) => { if (!over && ff.stdin.writable) for (const b of unpack(rtp.payload)) ff.stdin.write(b) }))
    try {
      pc.addTransceiver('video', { direction: 'recvonly' })
      await pc.setLocalDescription(await pc.createOffer())
      if (pc.iceGatheringState !== 'complete') await new Promise((ok) => { const t = setTimeout(ok, 2000); pc.iceGatheringStateChange.subscribe((s) => { if (s === 'complete') { clearTimeout(t); ok() } }) })
      await pc.setRemoteDescription({ type: 'answer', sdp: await this.exchange(pc.localDescription.sdp) })
    } catch (e) { finish(e.message) }
  }
}
