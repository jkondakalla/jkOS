// detector.js — "does this picture hold printed spaghetti?" Obico's failure model (one class, 416×416)
// on the server's own processor. Nothing leaves the house.
import { existsSync } from 'node:fs'
import jpeg from 'jpeg-js'

const N = 416

/** Bilinear crop of an RGBA picture into the model's planar 0–1 input. */
export function sample({ data, width }, [x0, y0, w, h], out = new Float32Array(3 * N * N)) {
  for (let j = 0; j < N; j++) {
    const fy = Math.min(h - 1.001, Math.max(0, ((j + 0.5) * h) / N - 0.5)), iy = fy | 0, ty = fy - iy
    for (let i = 0; i < N; i++) {
      const fx = Math.min(w - 1.001, Math.max(0, ((i + 0.5) * w) / N - 0.5)), ix = fx | 0, tx = fx - ix
      const a = ((y0 + iy) * width + x0 + ix) * 4, b = a + width * 4
      for (let c = 0; c < 3; c++) {
        const top = data[a + c] * (1 - tx) + data[a + 4 + c] * tx, low = data[b + c] * (1 - tx) + data[b + 4 + c] * tx
        out[c * N * N + j * N + i] = (top * (1 - ty) + low * ty) / 255
      }
    }
  }
  return out
}

/** The whole picture, then three squares across it: small tangles show up better closer in. */
export function tiles(w, h) {
  const z = Math.min(w, h), y = (h - z) >> 1
  return [[0, 0, w, h], [0, y, z, z], [(w - z) >> 1, y, z, z], [w - z, y, z, z]]
}

export class Detector {
  #session
  constructor(path) { this.path = path }
  get available() { return !!this.path && existsSync(this.path) }

  /** → [{ score, box: [x1, y1, x2, y2] }] in 0–1 of the whole picture, best first. */
  async look(picture, floor = 0.08) {
    const ort = await import('onnxruntime-node')
    this.#session ??= ort.InferenceSession.create(this.path, { intraOpNumThreads: 2 })
    const session = await this.#session.catch((e) => { this.#session = undefined; throw e })
    const img = jpeg.decode(picture, { useTArray: true, maxMemoryUsageInMB: 64 }), found = []
    for (const t of tiles(img.width, img.height)) {
      const out = await session.run({ [session.inputNames[0]]: new ort.Tensor('float32', sample(img, t), [1, 3, N, N]) })
      const boxes = out.boxes.data, confs = out.confs.data
      for (let k = 0; k < confs.length; k++) {
        if (confs[k] < floor) continue
        const at = (v, axis) => (t[axis] + v * t[2 + axis]) / (axis ? img.height : img.width)
        found.push({ score: confs[k], box: [at(boxes[k * 4], 0), at(boxes[k * 4 + 1], 1), at(boxes[k * 4 + 2], 0), at(boxes[k * 4 + 3], 1)] })
      }
    }
    return found.sort((a, b) => b.score - a.score)
  }

  async unload() { const s = this.#session; this.#session = undefined; await (await s?.catch(() => null))?.release() }
}
