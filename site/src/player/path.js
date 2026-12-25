// Paths as SVG writes them, as lists of absolute commands, so that one can turn into another and lines can be cut.
// The same as core/src/main/kotlin/dev/tessera/core/motion/SvgPath.kt.

const ROUND = 0.5522848
const NUMBER = /[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?/y

export class PathBuilder {
  parts = []
  x = 0
  y = 0

  move(x, y) {
    this.parts.push(['M', x, y])
    this.x = this.startX = x
    this.y = this.startY = y
  }

  line(x, y) {
    this.parts.push(['L', x, y])
    this.x = x
    this.y = y
  }

  quad(x1, y1, x, y) {
    this.parts.push(['Q', x1, y1, x, y])
    this.x = x
    this.y = y
  }

  cubic(x1, y1, x2, y2, x, y) {
    this.parts.push(['C', x1, y1, x2, y2, x, y])
    this.x = x
    this.y = y
  }

  close() {
    this.parts.push(['Z'])
    this.x = this.startX
    this.y = this.startY
  }

  rectangle(left, top, right, bottom, radius) {
    const r = Math.max(Math.min(radius, (right - left) / 2, (bottom - top) / 2), 0)
    const k = r * (1 - ROUND)
    this.move(left + r, top)
    this.line(right - r, top)
    if (r) this.cubic(right - k, top, right, top + k, right, top + r)
    this.line(right, bottom - r)
    if (r) this.cubic(right, bottom - k, right - k, bottom, right - r, bottom)
    this.line(left + r, bottom)
    if (r) this.cubic(left + k, bottom, left, bottom - k, left, bottom - r)
    this.line(left, top + r)
    if (r) this.cubic(left, top + k, left + k, top, left + r, top)
    this.close()
  }

  /** A circle with a wavy edge. */
  flower(cx, cy, radius, petals, depth) {
    const steps = petals * 8
    const turn = (2 * Math.PI) / steps
    const angle = (i) => i * turn - Math.PI / 2
    const reach = (i) => radius * (1 - depth / 2 + (depth / 2) * Math.cos((i * Math.PI) / 4))
    const point = (i) => [cx + reach(i) * Math.cos(angle(i)), cy + reach(i) * Math.sin(angle(i))]
    const way = (i) => {
      const change = ((-radius * depth) / 2) * petals * Math.sin((i * Math.PI) / 4)
      const [x, y] = [Math.cos(angle(i)), Math.sin(angle(i))]
      return [((change * x - reach(i) * y) * turn) / 3, ((change * y + reach(i) * x) * turn) / 3]
    }
    this.move(...point(0))
    for (let i = 0; i < steps; i++) {
      const [[x1, y1], [x2, y2], [startX, startY], [stopX, stopY]] = [point(i), point(i + 1), way(i), way(i + 1)]
      this.cubic(x1 + startX, y1 + startY, x2 - stopX, y2 - stopY, x2, y2)
    }
    this.close()
  }

  ellipse(cx, cy, rx, ry) {
    const kx = rx * ROUND
    const ky = ry * ROUND
    this.move(cx, cy - ry)
    this.cubic(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)
    this.cubic(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)
    this.cubic(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)
    this.cubic(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)
    this.close()
  }

  /** A curve through all points that does not swing past them. */
  smooth(points) {
    this.move(...points[0])
    for (let i = 0; i < points.length - 1; i++) {
      const [ax, ay] = points[i]
      const [bx, by] = points[i + 1]
      const before = points[i - 1] ?? points[i]
      const after = points[i + 2] ?? points[i + 1]
      const between = (y) => Math.min(Math.max(y, Math.min(ay, by)), Math.max(ay, by))
      this.cubic(ax + (bx - before[0]) / 6, between(ay + (by - before[1]) / 6), bx - (after[0] - ax) / 6, between(by - (after[1] - ay) / 6), bx, by)
    }
  }
}

export function parsePath(d) {
  const path = new PathBuilder()
  let at = 0
  let x = 0
  let y = 0
  let startX = 0
  let startY = 0
  let controlX = 0
  let controlY = 0
  let last = ' '
  const skip = () => {
    while (at < d.length && /[\s,]/.test(d[at])) at++
  }
  const number = () => {
    skip()
    NUMBER.lastIndex = at
    const found = NUMBER.exec(d)?.[0]
    if (!found) throw new Error(`The path needs a number at "${d.slice(at, at + 12)}"`)
    at += found.length
    return Number(found)
  }
  const flag = () => {
    skip()
    return d[at++] === '1'
  }
  for (skip(); at < d.length; skip()) {
    const command = /[a-z]/i.test(d[at]) ? d[at++] : last === 'M' ? 'L' : last === 'm' ? 'l' : last
    const kind = command.toUpperCase()
    const before = last.toUpperCase()
    const dx = command === kind ? 0 : x
    const dy = command === kind ? 0 : y
    if (kind === 'M') {
      startX = x = dx + number()
      startY = y = dy + number()
      path.move(x, y)
    } else if (kind === 'L') {
      x = dx + number()
      y = dy + number()
      path.line(x, y)
    } else if (kind === 'H') {
      x = dx + number()
      path.line(x, y)
    } else if (kind === 'V') {
      y = dy + number()
      path.line(x, y)
    } else if (kind === 'C' || kind === 'S') {
      const mirrored = before === 'C' || before === 'S'
      const x1 = kind === 'C' ? dx + number() : mirrored ? 2 * x - controlX : x
      const y1 = kind === 'C' ? dy + number() : mirrored ? 2 * y - controlY : y
      controlX = dx + number()
      controlY = dy + number()
      x = dx + number()
      y = dy + number()
      path.cubic(x1, y1, controlX, controlY, x, y)
    } else if (kind === 'Q' || kind === 'T') {
      const mirrored = before === 'Q' || before === 'T'
      controlX = kind === 'Q' ? dx + number() : mirrored ? 2 * x - controlX : x
      controlY = kind === 'Q' ? dy + number() : mirrored ? 2 * y - controlY : y
      x = dx + number()
      y = dy + number()
      path.quad(controlX, controlY, x, y)
    } else if (kind === 'A') {
      const [rx, ry, turn] = [number(), number(), number()]
      const [large, sweep] = [flag(), flag()]
      const toX = dx + number()
      const toY = dy + number()
      arc(path, x, y, rx, ry, turn, large, sweep, toX, toY)
      x = toX
      y = toY
    } else if (kind === 'Z') {
      path.close()
      x = startX
      y = startY
    } else {
      throw new Error(`A path has no command "${command}"`)
    }
    last = command
  }
  return path.parts
}

/** As cubic curves, by the method in the SVG specification (appendix B.2.4). */
function arc(path, x0, y0, radiusX, radiusY, turn, large, sweep, x, y) {
  if (x0 === x && y0 === y) return
  let rx = Math.abs(radiusX)
  let ry = Math.abs(radiusY)
  if (!rx || !ry) return path.line(x, y)
  const cosTurn = Math.cos((turn * Math.PI) / 180)
  const sinTurn = Math.sin((turn * Math.PI) / 180)
  const halfX = (x0 - x) / 2
  const halfY = (y0 - y) / 2
  const px = cosTurn * halfX + sinTurn * halfY
  const py = -sinTurn * halfX + cosTurn * halfY
  const scale = (px * px) / (rx * rx) + (py * py) / (ry * ry)
  if (scale > 1) {
    rx *= Math.sqrt(scale)
    ry *= Math.sqrt(scale)
  }
  const below = rx * rx * py * py + ry * ry * px * px
  const factor = Math.sqrt(Math.max((rx * rx * ry * ry - below) / below, 0)) * (large === sweep ? -1 : 1)
  const centerX = (factor * rx * py) / ry
  const centerY = (-factor * ry * px) / rx
  const cx = cosTurn * centerX - sinTurn * centerY + (x0 + x) / 2
  const cy = sinTurn * centerX + cosTurn * centerY + (y0 + y) / 2
  const angle = (ux, uy, vx, vy) => {
    const dot = (ux * vx + uy * vy) / Math.sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
    return Math.acos(Math.min(Math.max(dot, -1), 1)) * (Math.sign(ux * vy - uy * vx) || 1)
  }
  const start = angle(1, 0, (px - centerX) / rx, (py - centerY) / ry)
  let delta = angle((px - centerX) / rx, (py - centerY) / ry, (-px - centerX) / rx, (-py - centerY) / ry)
  if (!sweep && delta > 0) delta -= 2 * Math.PI
  if (sweep && delta < 0) delta += 2 * Math.PI
  const step = delta / 4
  const k = (4 / 3) * Math.tan(step / 4)
  const put = (ux, uy) => [cx + cosTurn * rx * ux - sinTurn * ry * uy, cy + sinTurn * rx * ux + cosTurn * ry * uy]
  for (let i = 0; i < 4; i++) {
    const a = start + i * step
    const b = a + step
    path.cubic(
      ...put(Math.cos(a) - k * Math.sin(a), Math.sin(a) + k * Math.cos(a)),
      ...put(Math.cos(b) + k * Math.sin(b), Math.sin(b) - k * Math.cos(b)),
      ...(i === 3 ? [x, y] : put(Math.cos(b), Math.sin(b))),
    )
  }
}

export const between = (from, to, by) => from.map((part, i) => part.map((value, k) => (k === 0 ? value : value + (to[i][k] - value) * by)))

export function trace(context, parts) {
  context.beginPath()
  for (const p of parts) {
    if (p[0] === 'M') context.moveTo(p[1], p[2])
    else if (p[0] === 'L') context.lineTo(p[1], p[2])
    else if (p[0] === 'C') context.bezierCurveTo(p[1], p[2], p[3], p[4], p[5], p[6])
    else if (p[0] === 'Q') context.quadraticCurveTo(p[1], p[2], p[3], p[4])
    else context.closePath()
  }
}

/** The first line of a path as short straight pieces, with how far along each of them is. The player on the phone cuts that one, too. */
export function measure(parts) {
  const points = []
  let [x, y, startX, startY, length] = [0, 0, 0, 0, 0]
  const add = (toX, toY) => {
    length += Math.hypot(toX - x, toY - y)
    points.push([toX, toY, length])
    x = toX
    y = toY
  }
  for (const p of parts) {
    if (p[0] === 'M') {
      if (points.length > 1) break
      points.length = 0
      ;[, x, y] = p
      startX = x
      startY = y
      points.push([x, y, 0])
    } else if (p[0] === 'L') {
      add(p[1], p[2])
    } else if (p[0] === 'Z') {
      add(startX, startY)
    } else {
      const [x0, y0] = [x, y]
      const steps = 24
      for (let i = 1; i <= steps; i++) {
        const t = i / steps
        const u = 1 - t
        if (p[0] === 'C') {
          add(u ** 3 * x0 + 3 * u * u * t * p[1] + 3 * u * t * t * p[3] + t ** 3 * p[5], u ** 3 * y0 + 3 * u * u * t * p[2] + 3 * u * t * t * p[4] + t ** 3 * p[6])
        } else {
          add(u * u * x0 + 2 * u * t * p[1] + t * t * p[3], u * u * y0 + 2 * u * t * p[2] + t * t * p[4])
        }
      }
    }
  }
  return { points, length }
}

/** Traces the part of a measured line between two shares of its length. False when nothing of it is left. */
export function traceTrimmed(context, { points, length }, start, stop) {
  if (!(start < stop) || !length) return false
  const from = Math.max(start, 0) * length
  const to = Math.min(stop, 1) * length
  if (from >= to) return false
  context.beginPath()
  let begun = false
  for (let i = 1; i < points.length; i++) {
    const [ax, ay, a] = points[i - 1]
    const [bx, by, b] = points[i]
    if (b <= from || b === a) continue
    const at = (distance) => [ax + ((bx - ax) * (distance - a)) / (b - a), ay + ((by - ay) * (distance - a)) / (b - a)]
    if (!begun) context.moveTo(...at(Math.max(from, a)))
    begun = true
    context.lineTo(...at(Math.min(to, b)))
    if (b >= to) break
  }
  return true
}
