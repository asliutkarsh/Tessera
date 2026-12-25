// Draws a Tessera design on a canvas, frame by frame, the way the app does: core/…/motion/MotionPainter.kt.
//
// A design is first put together for its data, which leaves a list of functions that draw. Whatever does not move is worked out only then.
import { color, css, gradientStops, mix } from './colors.js'
import { formula, isTrue, MISSING, Named, number } from './formula.js'
import { between, measure, parsePath, PathBuilder, trace, traceTrimmed } from './path.js'
import { GRID, icon, picture } from './pictures.js'
import { formatDate, formatNumber, isDatePattern, readDate } from './texts.js'

const BLENDS = { normal: 'source-over', add: 'lighter', screen: 'screen', overlay: 'overlay', multiply: 'multiply', softlight: 'soft-light' }
const FONTS = { sans: 'Roboto', default: 'Roboto', serif: '"Noto Serif"', mono: '"Roboto Mono"', monospace: '"Roboto Mono"' }
const DROPS = { baseline: 0, middle: 0.36, center: 0.36, top: 0.74 }
const SHARES = { start: 0, left: 0, middle: 0.5, center: 0.5, end: 1, right: 1 }
const FAR = 10000
const MAX_SHAPES = 700
const MAX_TAPS = 40
const MAX_TEXT = 1000
const MAX_COLORS = 30
const MAX_PATH = 20_000
/** What `{ }` may make of a text, such as a path. */
const MAX_WORDS = 200_000
/** How much there may be to do for one frame, in parts of a formula. The largest widgets of the app need an eighth of it. */
const MAX_WORK = 400_000
/** In milliseconds, for everything that is only worked out once. */
const MAX_TIME = 600
/** An outline crosses itself more often the longer it is, and every crossing is work for the browser. */
const tangled = (parts) => parts.length * 4 + parts.length ** 2 / 40
const DURATION = /^(h+:)?m+:ss$/
/** How the dots of a stack stand at its edge. */
const DOTS = 9

const still = (value) => ({ moves: false, of: () => value })
const list = (value) => (value === undefined || value === null ? [] : Array.isArray(value) ? value : [value])

export class Painter {
  /**
   * `data` has the answer of each source. `before` has what counters stood at before the last tap, and `entering` says whether things may come in.
   * `feels` has how the phone is held, and `card` is set for one of a stack: which one, of how many, and whether it was just turned to.
   */
  constructor(design, { width, height, data = {}, before = {}, entering = false, dark = false, now = new Date(), feels = {}, card = null }) {
    this.design = design
    this.width = width
    this.height = height
    ;[this.w, this.h] = design.size
    this.scale = Math.min(width / this.w, height / this.h)
    this.marginX = (width / this.scale - this.w) / 2
    this.marginY = (height / this.scale - this.h) / 2
    this.loop = Math.min(Math.max(design.loop ?? 4, 1), 20)
    Object.assign(this, { now, feels, card })
    this.frame = { number: 0, t: 0, age: 0, minutes: 0 }
    Object.assign(this, { count: 0, work: 0, begun: performance.now(), isFull: false })
    this.ruler = new OffscreenCanvas(1, 1).getContext('2d')
    this.functions = {
      'date/1': (pattern) => formatDate(now, String(pattern)),
      'date/2': (value, pattern) => this.date(value, String(pattern)),
      'time/2': (value, pattern) => this.date(value, String(pattern)),
      'until/1': (value) => Math.max(((readDate(value)?.getTime() ?? 0) - this.frame.now) / 1000, 0),
      'since/1': (value) => Math.max((this.frame.now - (readDate(value)?.getTime() ?? this.frame.now)) / 1000, 0),
      'clock/1': (pattern) => this.clock(String(pattern)),
      'upper/1': (text) => String(text ?? MISSING).toUpperCase(),
      'lower/1': (text) => String(text ?? MISSING).toLowerCase(),
    }
    const own = this.builtIn(data, before, entering, dark)
    const names = Object.create(own)
    for (const name of Object.keys(design.data ?? {})) names[name] = data[name] ?? {}
    for (const [name, value] of Object.entries(design.let ?? {})) {
      this.attempt(() => {
        names[name] = typeof value === 'string' ? this.named(this.formula(value), names) : value
      })
    }
    this.steps = []
    if (design.background) {
      const whole = new Path2D()
      whole.rect(-this.marginX - 1, -this.marginY - 1, this.w + 2 * this.marginX + 2, this.h + 2 * this.marginY + 2)
      this.attempt(() => {
        const paint = this.paint({}, design.background, names, false)
        if (paint) this.steps.push((c) => paint(c, 1) && c.fill(whole))
      })
    }
    this.isSeeThrough = !this.steps.length
    this.ground = this.steps.splice(0)
    this.steps.push(...this.all(design.draw, names))
    this.taps = []
    for (const tap of list(design.taps)) if (this.taps.length < MAX_TAPS) this.attempt(() => this.taps.push(...this.tapped(tap, names)))
    this.taps.splice(MAX_TAPS)
    if (card) this.taps.push({ left: width - 40, top: (height - card.count * DOTS - 40) / 2, width: 40, height: card.count * DOTS + 40, orders: [['add', 'card', 1]], label: `Next in ${card.name}` })
  }

  /** `at` is the moment to show, `age` for how many seconds the widget has been there, and `t` the seconds that everything moves by. */
  draw(context, at = Date.now(), age = 1000, t = (at / 1000) % 3600) {
    const time = new Date(at)
    this.frame = Object.assign(this.frame, {
      number: this.frame.number + 1, now: at, time, age, t,
      minutes: time.getHours() * 60 + time.getMinutes(),
    })
    context.save()
    context.scale(this.scale, this.scale)
    context.translate(this.marginX, this.marginY)
    context.lineJoin = 'round'
    context.textBaseline = 'alphabetic'
    context.fontKerning = 'normal'
    for (const step of this.ground) step(context, 1)
    // The next card of a stack comes up from below.
    if (this.card?.isNew) context.translate(0, (1 - easeOut(age / 0.5)) * (this.h + 2 * this.marginY))
    for (const step of this.steps) step(context, 1)
    context.restore()
    if (this.card) this.dots(context)
  }

  dots(c) {
    const { index, count } = this.card
    const [x, top] = [this.width - DOTS, (this.height - count * DOTS) / 2]
    c.save()
    c.fillStyle = 'rgb(0 0 0 / 0.35)'
    c.beginPath()
    c.roundRect(x - DOTS / 2, top - 2, DOTS, count * DOTS + 4, DOTS / 2)
    c.fill()
    for (let i = 0; i < count; i++) {
      c.fillStyle = i === index ? '#fff' : 'rgb(255 255 255 / 0.5)'
      c.beginPath()
      c.arc(x, top + (i + 0.5) * DOTS, i === index ? 2.6 : 1.9, 0, 2 * Math.PI)
      c.fill()
    }
    c.restore()
  }

  /**
   * A drawing can come from anybody, and must not keep the page busy, neither now nor in every frame. What is too much for it is left out.
   * `work` is what the part that comes now takes in a frame.
   */
  spend(work) {
    this.work += work
    if (this.work > MAX_WORK || performance.now() - this.begun > MAX_TIME) this.isFull = true
    if (this.isFull) fail('This is too much for one widget')
  }

  formula(text) {
    const node = formula(text, this.functions)
    this.spend(node.work)
    return node
  }

  attempt(block) {
    if (this.isFull) return
    try {
      block()
    } catch (e) {
      // As in the app: what has a mistake in it is left out, and the rest is drawn.
      ;(this.problems ??= []).push(e.message)
    }
  }

  named(node, scope) {
    const value = new Named(this.frame, node, scope)
    return value.moves() ? value : value.of()
  }

  builtIn(data, before, entering, dark) {
    const names = Object.create(null)
    const live = (of) => new Named(this.frame, { of, known: () => true, moves: () => true }, names)
    const { frame, now, loop, feels } = this
    Object.assign(names, {
      t: live(() => frame.t), loop, p: live(() => (frame.t / loop) % 1), age: live(() => frame.age),
      enter: entering ? live(() => easeOut(frame.age / 0.9)) : 1,
      hour: live(() => Math.floor(frame.minutes / 60)), minute: live(() => frame.minutes % 60), minutes: live(() => frame.minutes), second: live(() => frame.t % 60),
      day: now.getDate(), month: now.getMonth() + 1, year: now.getFullYear(), weekday: now.getDay() || 7, yearday: Number(formatDate(now, 'D')),
      time: live(() => this.clock('time')), dark: dark ? 1 : 0, width: this.w, height: this.h,
      left: -this.marginX, top: -this.marginY, right: this.w + this.marginX, bottom: this.h + this.marginY,
      live: 1, tiltX: live(() => feels.tiltX ?? 0), tiltY: live(() => feels.tiltY ?? 0.5), compass: live(() => feels.compass ?? 0),
    })
    for (const [name, { type }] of Object.entries(this.design.data ?? {})) {
      const to = number(data[name]?.value)
      const from = before[name] ?? (entering ? 0 : to)
      names[`${name}_shown`] = from === to ? to : live(() => from + (to - from) * easeOut(frame.age / (name in before ? 0.7 : 1.4)))
      names[`${name}_age`] = name in before ? live(() => frame.age) : 1000
      if (type === 'timer' || type === 'music') {
        const { start, end, left, passed } = data[name] ?? {}
        names[`${name}_left`] = end && data[name].playing !== 0 ? live(() => Math.max((end - Date.now()) / 1000, 0)) : (left ?? 0)
        names[`${name}_passed`] = start && data[name].playing !== 0 ? live(() => Math.max((Date.now() - start) / 1000, 0)) : (passed ?? 0)
      }
    }
    return names
  }

  date(value, pattern) {
    const date = readDate(value)
    return date ? formatDate(date, pattern) : MISSING
  }

  clock(pattern) {
    return formatDate(this.frame.time ?? this.now, pattern)
  }

  // What is written in a design

  value(json, scope) {
    if (json === true || json === false) return still(json ? 1 : 0)
    if (typeof json !== 'string') return still(json ?? undefined)
    const node = this.formula(json)
    if (!node.moves(scope)) return still(node.of(scope))
    return { moves: true, of: () => node.of(scope) }
  }

  number(json, scope, otherwise) {
    if (json === undefined || json === null) return still(otherwise)
    if (typeof json === 'number') return still(json)
    const value = this.value(json, scope)
    return value.moves ? { moves: true, of: () => number(value.of()) } : still(number(value.of()))
  }

  numbers(json, scope) {
    return list(json).map((it) => this.number(it, scope, 0))
  }

  /** Fills in `{formula}` and `{formula|pattern}`. */
  words(text, scope) {
    const parts = String(text).split(/\{([^{}]*)\}/).map((part, i) => {
      if (i % 2 === 0) return still(part)
      const bar = [...part.matchAll(/(?<!\|)\|(?!\|)/g)].at(-1)?.index
      const pattern = bar === undefined ? undefined : part.slice(bar + 1).trim() || undefined
      const node = this.formula(bar === undefined ? part : part.slice(0, bar))
      const moves = node.moves(scope)
      const of = () => {
        const value = node.of(scope)
        if (value === undefined || (typeof value === 'number' && !node.known(scope))) return MISSING
        if (moves && typeof value === 'string') return value
        if (pattern && DURATION.test(pattern)) return duration(number(value), pattern)
        if (moves) {
          const [whole, decimals = ''] = (pattern ?? '0').split('.')
          return formatNumber(decimals ? value : Math.floor(value + 0.5), decimals ? `0.${'0'.repeat(decimals.length)}` : '0'.repeat(Math.max((whole.match(/0/g) ?? []).length, 1)))
        }
        if (pattern && isDatePattern(pattern)) return this.date(value, pattern)
        if (pattern) return formatNumber(number(value), pattern)
        return typeof value === 'number' ? formatNumber(value) : String(value)
      }
      return moves ? { moves, of } : still(of())
    })
    // Only text that is shown can move, and that is cut anyway.
    if (parts.some((it) => it.moves)) {
      const pieces = parts.map((it) => (it.moves ? it : still(it.of().slice(0, MAX_TEXT))))
      return { moves: true, of: () => pieces.map((it) => it.of()).join('') }
    }
    let all = ''
    for (const part of parts) if ((all += part.of()).length > MAX_WORDS) fail('This text is too long')
    return still(all)
  }

  path(d, scope) {
    const text = d.includes('{') ? this.words(d, scope).of() : d
    this.spend(text.length / 2)
    return parsePath(text)
  }

  // Shapes

  all(elements, scope) {
    const steps = []
    for (const element of list(elements)) {
      if (this.isFull || this.count > MAX_SHAPES) break
      steps.push(this.element(element, scope))
    }
    return steps.filter(Boolean)
  }

  element(json, scope) {
    let step = null
    this.attempt(() => {
      if (++this.count > MAX_SHAPES) return
      this.spend(20)
      const condition = json.if === undefined ? still(1) : this.value(json.if, scope)
      if (!condition.moves && !isTrue(condition.of())) return
      const opacity = this.number(json.opacity, scope, 1)
      if (!opacity.moves && opacity.of() <= 0) return
      const draw = this.shape(json, scope)
      if (!draw) return
      const move = this.move(json, scope)
      step = (c, above) => {
        if (condition.moves && !isTrue(condition.of())) return
        const visible = above * opacity.of()
        if (!(visible > 0)) return
        if (!move) return draw(c, visible)
        c.save()
        move(c)
        draw(c, visible)
        c.restore()
      }
    })
    return step
  }

  move(json, scope) {
    const [translate, rotate, scale] = [json.translate, json.rotate, json.scale].map((it) => this.numbers(it, scope))
    const steps = []
    if (translate.length) steps.push((c) => c.translate(translate[0].of(), translate[1]?.of() ?? 0))
    const pivot = list(json.pivot).length === 2 ? this.numbers(json.pivot, scope) : this.middle(json, scope)
    if (rotate.length) {
      const [x, y] = rotate.length === 3 ? rotate.slice(1) : pivot
      steps.push((c) => {
        c.translate(x.of(), y.of())
        c.rotate((rotate[0].of() * Math.PI) / 180)
        c.translate(-x.of(), -y.of())
      })
    }
    if (scale.length) {
      const [x, y] = pivot
      steps.push((c) => {
        const by = scale[0].of()
        c.translate(x.of(), y.of())
        c.scale(by, scale[1]?.of() ?? by)
        c.translate(-x.of(), -y.of())
      })
    }
    if (json.clip) steps.push(this.clip(json.clip, scope))
    return steps.length ? (c) => steps.forEach((step) => step(c)) : null
  }

  middle(json, scope) {
    const half = (from, size) => {
      const [a, b] = [this.number(json[from], scope, 0), this.number(json[size], scope, 0)]
      return { moves: a.moves || b.moves, of: () => a.of() + b.of() / 2 }
    }
    switch (json.type) {
      case 'circle': case 'ellipse': case 'arc': case 'flower': case 'icon': return [this.number(json.cx, scope, 0), this.number(json.cy, scope, 0)]
      case 'rect': case 'chart': case 'image': return [half('x', 'width'), half('y', 'height')]
      case 'text': return [this.number(json.x, scope, 0), this.number(json.y, scope, 0)]
      default: return [still(0), still(0)]
    }
  }

  clip(json, scope) {
    if (typeof json === 'string') json = { type: 'path', d: json }
    const of = (key) => this.number(json[key], scope, 0)
    if (json.type === 'rect') {
      const [x, y, width, height, radius] = ['x', 'y', 'width', 'height', 'rx'].map(of)
      return (c) => {
        c.beginPath()
        rectangle(c, x.of(), y.of(), width.of(), height.of(), radius.of())
        c.clip()
      }
    }
    if (json.type === 'path' || json.type === 'flower') {
      const parts = json.type === 'path' ? this.path(json.d, scope) : this.flower(json, scope)
      this.spend(tangled(parts))
      const path = solid(parts)
      return (c) => c.clip(path)
    }
    const [cx, cy, rx, ry] = json.type === 'circle' ? [of('cx'), of('cy'), of('r'), of('r')] : [of('cx'), of('cy'), of('rx'), of('ry')]
    return (c) => {
      c.beginPath()
      c.ellipse(cx.of(), cy.of(), Math.max(rx.of(), 0), Math.max(ry.of(), 0), 0, 0, 2 * Math.PI)
      c.clip()
    }
  }

  shape(json, scope) {
    const of = (key, otherwise = 0) => this.number(json[key], scope, otherwise)
    switch (json.type) {
      case 'rect': {
        const [x, y, width, height, radius] = [of('x'), of('y'), of('width'), of('height'), of('rx')]
        return this.both(json, scope, (c) => {
          c.beginPath()
          rectangle(c, x.of(), y.of(), width.of(), height.of(), radius.of())
        })
      }
      case 'circle': {
        const [cx, cy, r] = [of('cx'), of('cy'), of('r')]
        return this.both(json, scope, (c) => {
          c.beginPath()
          if (r.of() > 0) c.arc(cx.of(), cy.of(), r.of(), 0, 2 * Math.PI)
        })
      }
      case 'ellipse': {
        const [cx, cy, rx, ry] = [of('cx'), of('cy'), of('rx'), of('ry')]
        return this.both(json, scope, (c) => {
          c.beginPath()
          c.ellipse(cx.of(), cy.of(), Math.abs(rx.of()), Math.abs(ry.of()), 0, 0, 2 * Math.PI)
        })
      }
      case 'arc': {
        const [cx, cy, r, from, sweep] = [of('cx'), of('cy'), of('r'), of('from'), of('sweep')]
        const pie = isTrue(of('pie').of())
        return this.both(json, scope, (c) => {
          c.beginPath()
          const turn = sweep.of()
          if (!turn) return
          const whole = Math.abs(turn) >= 360
          const start = ((from.of() - 90) * Math.PI) / 180
          if (pie && !whole) c.moveTo(cx.of(), cy.of())
          c.arc(cx.of(), cy.of(), Math.abs(r.of()), start, whole ? start + 2 * Math.PI : start + (turn * Math.PI) / 180, turn < 0 && !whole)
          if (pie || whole) c.closePath()
        }, !pie)
      }
      case 'line': {
        const [x1, y1, x2, y2] = [of('x1'), of('y1'), of('x2'), of('y2')]
        return this.both(json, scope, (c) => {
          c.beginPath()
          c.moveTo(x1.of(), y1.of())
          c.lineTo(x2.of(), y2.of())
        }, true)
      }
      case 'path': {
        const from = this.path(json.d, scope)
        return this.drawPath(json, scope, from, json.to === undefined ? null : this.path(json.to, scope))
      }
      case 'flower': return this.drawPath(json, scope, this.flower(json, scope), null)
      case 'icon': return this.icon(json, scope)
      case 'image': return this.image(json, scope)
      case 'wave': return this.wave(json, scope)
      case 'chart': return this.chart(json, scope)
      case 'text': return this.text(json, scope)
      case 'group': return group(this.all(json.draw, Object.create(scope)))
      case 'repeat': return this.repeat(json, scope)
      default: throw new Error(`There is no type "${json.type}"`)
    }
  }

  flower(json, scope) {
    const of = (key, otherwise = 0) => this.number(json[key], scope, otherwise).of()
    const path = new PathBuilder()
    path.flower(of('cx'), of('cy'), of('r'), Math.min(Math.max(Math.trunc(of('petals', 9)), 2), 40), Math.min(Math.max(of('depth', 0.12), 0), 1))
    return path.parts
  }

  icon(json, scope) {
    const name = this.words(json.name, scope).of().trim()
    const scale = this.number(json.size, scope, 24).of() / GRID
    const outline = icon(name) ?? fail(`There is no icon "${name}"`)
    this.spend(outline.length * 2)
    const path = solid(outline.map(([command, ...numbers]) => [command, ...numbers.map((it) => it * scale)]))
    const [cx, cy] = [this.number(json.cx, scope, 0), this.number(json.cy, scope, 0)]
    const moved = { x: 0, y: 0 }
    const draw = this.both(json, scope, () => path, false, undefined, moved)
    return draw && ((c, opacity) => {
      Object.assign(moved, { x: cx.of(), y: cy.of() })
      c.save()
      c.translate(moved.x, moved.y)
      draw(c, opacity)
      c.restore()
    })
  }

  image(json, scope) {
    const address = this.value(json.src, scope).of()
    if (typeof address !== 'string') return null
    const [width, height, radius] = ['width', 'height', 'rx'].map((key) => this.number(json[key], scope, 0).of())
    if (!(width > 0 && height > 0)) return null
    const draw = picture(address, width, height, json.tint ? color(this.words(json.tint, scope).of()) : null, solid)
    const [x, y] = [this.number(json.x, scope, 0), this.number(json.y, scope, 0)]
    return draw && ((c, opacity) => {
      c.save()
      c.globalAlpha = Math.min(opacity, 1)
      c.globalCompositeOperation = 'source-over'
      c.translate(x.of(), y.of())
      if (radius > 0) {
        c.beginPath()
        rectangle(c, 0, 0, width, height, radius)
        c.clip()
      }
      draw(c)
      c.restore()
    })
  }

  repeat(json, scope) {
    const entries = json.over === undefined ? null : list(this.value(json.over, scope).of())
    const count = Math.min(Math.max(Math.trunc(this.number(json.count, scope, entries?.length ?? 0).of()), 0), entries?.length ?? 200)
    const index = json.index ?? (entries ? 'i' : (json.as ?? 'i'))
    const steps = []
    for (let i = 0; i < count && !this.isFull && this.count <= MAX_SHAPES; i++) {
      const inner = Object.create(scope)
      inner[index] = i
      if (entries) inner[json.as ?? 'item'] = entries[i]
      steps.push(...this.all(json.draw, inner))
    }
    return group(steps)
  }

  drawPath(json, scope, from, to) {
    const by = this.number(json.by, scope, 0)
    const trim = this.numbers(json.trim, scope)
    const start = trim.length > 1 ? trim[0] : still(0)
    const stop = trim.at(-1) ?? still(1)
    // As the app counts it: each part has its command, two numbers for where it starts, and its own.
    if (from.reduce((sum, part) => sum + part.length + 2, 0) > MAX_PATH) fail('This path is too long. Draw it with fewer points')
    this.spend(from.length * (trim.length ? 30 : to ? 10 : 2))
    if (json.stroke) this.spend(tangled(from))
    const parts = to ? () => between(from, to, by.of()) : () => from
    const fixed = to && by.moves ? null : solid(parts())
    let line
    const outline = (c) => {
      if (trim.length && (start.of() > 0 || stop.of() < 1)) {
        const measured = fixed ? (line ??= measure(parts())) : measure(parts())
        if (!traceTrimmed(c, measured, start.of(), stop.of())) c.beginPath()
        return undefined
      }
      if (fixed) return fixed
      trace(c, parts())
      return undefined
    }
    const whole = (c) => {
      if (fixed) return fixed
      trace(c, parts())
      return undefined
    }
    return this.both(json, scope, whole, false, outline)
  }

  wave(json, scope) {
    const fixed = (key, otherwise) => this.number(json[key], scope, otherwise).of()
    const length = Math.max(fixed('length', 120), 8)
    const x = fixed('x', -this.marginX)
    const width = fixed('width', this.w + 2 * this.marginX)
    const rise = fixed('height', 8)
    const depth = fixed('depth', 2 * (this.h + this.marginY))
    const path = new PathBuilder()
    let at = x - length
    path.move(at, 0)
    for (let i = Math.min(Math.max(Math.ceil(width / length), 0), 200) + 2; i > 0; i--) {
      path.cubic(at + length * 0.182, -rise, at + length * 0.318, -rise, at + length / 2, 0)
      path.cubic(at + length * 0.682, rise, at + length * 0.818, rise, at + length, 0)
      at += length
    }
    if (json.fill !== undefined && json.fill !== null) {
      path.line(at, depth)
      path.line(x - length, depth)
      path.close()
    }
    this.spend(path.parts.length * 2)
    const outline = solid(path.parts)
    const narrow = x > -this.marginX || x + width < this.w + this.marginX
    const [speed, shift, y] = [this.number(json.speed, scope, 20), this.number(json.shift, scope, 0), this.number(json.y, scope, 0)]
    const moved = { x: 0, y: 0 }
    const draw = this.both(json, scope, () => outline, false, undefined, moved)
    return (c, opacity) => {
      const way = speed.of() * this.frame.t + shift.of()
      moved.x = way - length * Math.floor(way / length)
      moved.y = y.of()
      c.save()
      if (narrow) {
        c.beginPath()
        c.rect(x, -FAR, width, 2 * FAR)
        c.clip()
      }
      c.translate(moved.x, moved.y)
      draw(c, opacity)
      c.restore()
    }
  }

  chart(json, scope) {
    const entries = this.value(json.over, scope).of()
    if (!Array.isArray(entries)) return null
    const numbers = entries.slice(-120).flatMap((entry) => {
      if (json.value === undefined) return entry === null || entry === undefined ? [] : [number(entry)]
      const inner = Object.create(scope)
      inner[json.as ?? 'item'] = entry
      const value = this.formula(json.value).of(inner)
      return value === undefined ? [] : [number(value)]
    })
    if (numbers.length < 2) return null
    const of = (key, otherwise = 0) => this.number(json[key], scope, otherwise).of()
    const [low, high] = [of('min', Math.min(...numbers)), of('max', Math.max(...numbers))]
    const [x, y, width, height] = [of('x'), of('y'), of('width'), of('height')]
    const points = numbers.map((it, i) => [x + (width * i) / (numbers.length - 1), y + height * (1 - (high > low ? Math.min(Math.max((it - low) / (high - low), 0), 1) : 0.5))])
    const through = () => {
      const path = new PathBuilder()
      if (of('smooth', 1) > 0) path.smooth(points)
      else points.forEach(([px, py], i) => (i ? path.line(px, py) : path.move(px, py)))
      return path
    }
    const steps = []
    if (json.fill !== undefined) {
      const path = through()
      path.line(x + width, y + height)
      path.line(x, y + height)
      path.close()
      const area = solid(path.parts)
      const paint = this.paint(json, json.fill, scope, false)
      if (paint) steps.push((c, opacity) => paint(c, opacity) && c.fill(area))
    }
    if (json.stroke !== undefined) {
      steps.push(this.drawPath({ ...json, fill: undefined }, scope, through().parts, null))
      if (json.dot !== undefined) {
        const paint = this.paint(json, json.stroke, scope, false)
        const [lastX, lastY] = points.at(-1)
        const dot = this.number(json.dot, scope, 0)
        if (paint) steps.push((c, opacity) => {
          if (!paint(c, opacity)) return
          c.beginPath()
          c.arc(lastX, lastY, Math.max(dot.of(), 0), 0, 2 * Math.PI)
          c.fill()
        })
      }
    }
    return group(steps)
  }

  text(json, scope) {
    const weight = Math.min(Math.max(Math.trunc(this.number(json.weight, scope, 400).of()), 100), 900)
    const style = `${this.number(json.italic, scope, 0).of() > 0 ? 'italic ' : ''}${weight}`
    const family = FONTS[(json.font ?? 'default').toLowerCase()] ?? fail('"font" is sans, serif or mono')
    const share = SHARES[json.anchor ?? 'start'] ?? fail('"anchor" is start, middle or end')
    const drop = DROPS[json.valign ?? 'baseline'] ?? fail('"valign" is baseline, middle or top')
    const content = this.words(json.text ?? fail('"text" is missing'), scope)
    let size = this.number(json.size, scope, 16)
    let rows = null
    if (!content.moves) {
      const text = content.of().slice(0, MAX_TEXT)
      if (!text.trim()) return null
      this.spend(text.length)
      rows = text.split('\n')
      if (json.maxWidth !== undefined && !size.moves) {
        // Each row is measured again with every word.
        this.spend(text.length ** 2 / 20)
        const fitted = this.fit(text, size.of(), this.number(json.maxWidth, scope, 0).of(), Math.min(Math.max(Math.trunc(this.number(json.lines, scope, 1).of()), 1), 12), style, family)
        rows = fitted.rows
        size = still(fitted.size)
      }
    }
    const paint = this.paint(json, json.fill ?? '#ffffff', scope, false)
    if (!paint) return null
    const [x, y, lineHeight] = [this.number(json.x, scope, 0), this.number(json.y, scope, 0), this.number(json.lineHeight, scope, 1.25)]
    const align = ['left', 'center', 'right'][share * 2]
    return (c, opacity) => {
      const height = size.of()
      if (!(height > 0) || !paint(c, opacity)) return
      c.font = `${style} ${height}px ${family}, sans-serif`
      c.textAlign = align
      const lines = rows ?? [content.of().slice(0, MAX_TEXT)]
      // All lines together are in the middle, not just the first.
      const above = drop === DROPS.middle ? (lines.length - 1) / 2 : 0
      for (let i = 0; i < lines.length; i++) c.fillText(lines[i], x.of(), y.of() + height * drop + height * lineHeight.of() * (i - above))
    }
  }

  /** Over several lines, then a little smaller, and only then with something left out: core/…/motion/Fit.kt. */
  fit(text, size, width, lines, style, family) {
    this.ruler.font = `${style} 100px ${family}, sans-serif`
    const wide = (words, size) => (this.ruler.measureText(words).width * size) / 100
    const wrap = (size) => text.split('\n').flatMap((paragraph) => {
      const rows = []
      let row = ''
      for (const word of paragraph.split(' ').filter(Boolean)) {
        const longer = row ? `${row} ${word}` : word
        if (row && wide(longer, size) > width) {
          rows.push(row)
          row = word
        } else {
          row = longer
        }
      }
      return [...rows, row]
    })
    let smaller = size
    for (let i = 0; i < 5; i++) {
      const rows = wrap(smaller)
      if (rows.length <= lines && rows.every((it) => wide(it, smaller) <= width)) return { rows, size: smaller }
      smaller -= (size * 0.3) / 5
    }
    if (width > 0 && /\d/.test(text) && !/[\p{L}\n]/u.test(text)) return { rows: [text], size: (smaller * width) / wide(text, smaller) }
    const rows = wrap(smaller)
    const kept = rows.slice(0, lines)
    if (rows.length > lines) kept[lines - 1] = rows.slice(lines - 1).join(' ')
    return {
      size: smaller,
      rows: kept.map((row) => {
        if (wide(row, smaller) <= width) return row
        const letters = [...row]
        while (letters.length > 1 && wide(`${letters.join('').trimEnd()}…`, smaller) > width) letters.pop()
        // Not in the middle of a number.
        const part = /[\d.,:]/
        if (part.test(letters.at(-1)) && part.test([...row][letters.length])) {
          const before = letters.join('').replace(/[\d.,:]+$/, '')
          if (before) return `${before.trimEnd()}…`
        }
        return `${letters.join('').trimEnd()}…`
      }),
    }
  }

  // Colours

  /** Fills, then strokes. `outline` puts a path into the canvas, or returns one that is ready. */
  both(json, scope, outline, line = false, edge = outline, moved = undefined) {
    const steps = []
    const add = (spec, isStroke, path) => this.attempt(() => {
      const paint = this.paint(json, spec, scope, isStroke, moved)
      if (paint) steps.push((c, opacity) => {
        if (!paint(c, opacity)) return
        const ready = path(c)
        if (isStroke) ready ? c.stroke(ready) : c.stroke()
        else ready ? c.fill(ready) : c.fill()
      })
    })
    if (json.fill !== undefined && json.fill !== null) add(json.fill, line, line ? edge : outline)
    if (json.stroke !== undefined && json.stroke !== null) add(json.stroke, true, edge)
    return group(steps)
  }

  /** A function that sets up the canvas for one colour. It says false when there is nothing to see. */
  paint(json, spec, scope, isStroke, moved) {
    const set = this.fill(spec, scope, moved)
    if (!set) return null
    const blend = BLENDS[json.blend ?? 'normal'] ?? fail(`"blend" is one of ${Object.keys(BLENDS).join(', ')}`)
    const width = this.number(json.strokeWidth, scope, 2)
    const [cap, join] = [json.cap ?? 'round', json.join ?? 'round']
    return (c, opacity) => {
      if (isStroke) {
        const thick = width.of()
        if (!(thick > 0)) return false
        c.lineWidth = thick
        c.lineCap = cap
        c.lineJoin = join
        c.strokeStyle = set(c)
      } else {
        c.fillStyle = set(c)
      }
      c.globalAlpha = Math.min(opacity, 1)
      c.globalCompositeOperation = blend
      return true
    }
  }

  fill(spec, scope, moved) {
    if (typeof spec === 'string') {
      const text = spec.includes('{') ? this.words(spec, scope).of() : spec
      if (text === 'none') return null
      const known = color(text)
      if (!known[3]) return null
      const style = css(known)
      return () => style
    }
    const colors = list(spec.mix ?? spec.colors).map((it) => color(it.includes('{') ? this.words(it, scope).of() : it))
    if (colors.length < 2 || colors.length > MAX_COLORS) fail(`A gradient needs 2 to ${MAX_COLORS} "colors"`)
    if (spec.mix) {
      const by = this.number(spec.by, scope, 0)
      if (!by.moves) {
        const style = css(mix(colors[0], colors[1], by.of()))
        return () => style
      }
      return () => css(mix(colors[0], colors[1], by.of()))
    }
    const stops = spec.stops ? this.numbers(spec.stops, scope).map((it) => it.of()) : null
    const all = gradientStops(colors, stops)
    this.spend(all.length * 10)
    const kind = ['linear', 'radial', 'sweep'].find((it) => spec[it]) ?? fail('A gradient is "linear", "radial" or "sweep"')
    const points = this.numbers(spec[kind], scope)
    const make = (c) => {
      const p = points.map((it) => it.of())
      if (moved) {
        p[0] -= moved.x
        p[1] -= moved.y
        if (kind === 'linear') {
          p[2] -= moved.x
          p[3] -= moved.y
        }
      }
      const gradient = kind === 'linear' ? c.createLinearGradient(...p) : kind === 'radial' ? c.createRadialGradient(p[0], p[1], 0, p[0], p[1], Math.max(p[2], 0.01)) : c.createConicGradient(0, p[0], p[1])
      for (const [at, value] of all) gradient.addColorStop(at, value)
      return gradient
    }
    if (moved || points.some((it) => it.moves)) return make
    let made
    return (c) => (made ??= make(c))
  }

  // Taps

  tapped(json, scope) {
    if (json.count === undefined) return this.tap(json, scope)
    const count = Math.min(Math.max(Math.trunc(this.number(json.count, scope, 0).of()), 0), 40)
    return Array.from({ length: count }, (_, i) => this.tap(json, Object.assign(Object.create(scope), { [json.index ?? 'i']: i }))).flat()
  }

  /** The one place of a tap, or none if there is nothing to do for now. */
  tap(json, scope) {
    this.spend(20)
    if (json.if !== undefined && !isTrue(this.value(json.if, scope).of())) return []
    const orders = list(json.do).map((it) => this.words(it, scope).of().trim()).filter((it) => it && it !== 'none')
    if (!orders.length) return []
    const area = this.numbers(json.area, scope).map((it) => it.of())
    const [x, y, width, height] = area.length === 4 ? area : [-this.marginX, -this.marginY, this.w + 2 * this.marginX, this.h + 2 * this.marginY]
    return [{
      left: (x + this.marginX) * this.scale, top: (y + this.marginY) * this.scale, width: width * this.scale, height: height * this.scale,
      orders: orders.map((it) => it.split(/:(?!\/\/)/)), label: json.label ? this.words(json.label, scope).of() : this.design.name,
    }]
  }
}

const easeOut = (x) => 1 - (1 - Math.min(Math.max(x, 0), 1)) ** 3

/** So many seconds as `m:ss` or `h:mm:ss`. The first part goes on counting. */
const duration = (seconds, pattern) => {
  const parts = pattern.split(':')
  const whole = Math.floor(seconds)
  const numbers = parts.length === 3 ? [Math.floor(whole / 3600), Math.floor(whole / 60) % 60, whole % 60] : [Math.floor(whole / 60), whole % 60]
  return numbers.map((it, i) => String(it).padStart(parts[i].length, '0')).join(':')
}

const fail = (message) => {
  throw new Error(message)
}
const group = (steps) => (steps.length === 0 ? null : steps.length === 1 ? steps[0] : (c, opacity) => {
  for (const step of steps) step(c, opacity)
})

function solid(parts) {
  const path = new Path2D()
  for (const p of parts) {
    if (p[0] === 'M') path.moveTo(p[1], p[2])
    else if (p[0] === 'L') path.lineTo(p[1], p[2])
    else if (p[0] === 'C') path.bezierCurveTo(p[1], p[2], p[3], p[4], p[5], p[6])
    else if (p[0] === 'Q') path.quadraticCurveTo(p[1], p[2], p[3], p[4])
    else path.closePath()
  }
  return path
}

function rectangle(c, x, y, width, height, radius) {
  if (width < 0) [x, width] = [x + width, -width]
  if (height < 0) [y, height] = [y + height, -height]
  if (radius > 0) c.roundRect(x, y, width, height, Math.min(radius, width / 2, height / 2))
  else c.rect(x, y, width, height)
}
