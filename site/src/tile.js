// A widget on the page: a canvas that a design is drawn on, and that can be tapped.
import { animate, hover, press } from 'motion'
import { example, tick, turn } from './player/own.js'
import { Painter } from './player/painter.js'
import { counted, sampleData } from './player/samples.js'
import { world } from './world.js'

const FRAME = 1000 / 60
/** What all widgets together may take of a frame, in milliseconds, so that scrolling stays smooth. */
const BUDGET = 7
/** Milliseconds for one picture of one widget, after which something is wrong with it. */
const SLOW = 120
const start = performance.now()
/** Goes on when the page is paused, but the widgets then stay where they were. */
let clock = 40
const tiles = new Set()
const visible = new Set()

const fonts = Promise.all(['400 20px Roboto', 'italic 400 20px Roboto', '400 20px "Noto Serif"', '400 20px "Roboto Mono"'].map((font) => document.fonts.load(font, 'Az09')))

const watcher = new IntersectionObserver((entries) => {
  for (const { target, isIntersecting } of entries) {
    if (isIntersecting) visible.add(target.tile)
    else visible.delete(target.tile)
    target.tile.seen(isIntersecting)
  }
}, { rootMargin: '120px' })
const sizes = new ResizeObserver((entries) => entries.forEach(({ target }) => target.tile.resize()))

/** Taps that change something on the phone itself. Here all widgets share one that is made up. */
const SWITCHES = {
  torch: ({ torch }) => ({ torch: torch ? 0 : 1 }),
  ringer: ({ ringer }, to) => ({ ringer: to ?? (ringer === 'ring' ? 'vibrate' : 'ring') }),
  volume: ({ volume }, to) => ({ volume: to === 'mute' ? (volume ? 0 : 60) : Math.min(Math.max(volume + (to === 'up' ? 10 : -10), 0), 100) }),
  media: ({ playing }, to) => (to === 'play' ? { playing: playing ? 0 : 1 } : { playing: 1 }),
}
const COUNTS = {
  add: (value, by = 1) => Math.max(Math.round((value + Number(by)) * 1e6) / 1e6, 0),
  set: (_, to) => Math.max(Number(to), 0),
  roll: (_, sides = 6) => 1 + Math.floor(Math.random() * Number(sides)),
  reset: () => 0,
}
const PLACES = { alarms: 'your alarms', calendar: 'your calendar', phone: 'the phone app', messages: 'your messages', maps: 'your maps', contacts: 'your contacts', settings: 'the settings', battery: 'the battery settings', apps: 'all your apps', timer: 'a timer', calculator: 'the calculator', store: 'the app store', camera: 'the camera', gallery: 'your photos', music: 'your music', weather: 'the weather app', fitness: 'the fitness app', mail: 'your mail', browser: 'the browser', search: 'a search', voice: 'the voice assistant' }

/** What a tap would open on a phone, in words. */
function opens([act, name, index], data) {
  if (act.startsWith('https://')) return `opens ${URL.parse?.(act)?.host || 'a page on the web'}`
  if (act === 'edit') return 'lets you fill this in'
  if (act === 'call' || act === 'message') return `${act === 'call' ? 'calls' : 'writes to'} ${data[name]?.items?.[index ?? 0]?.name ?? 'them'}`
  if (act === 'refresh') return 'reads everything again'
  if (act !== 'open') return null
  const app = data[name]?.items?.[index ?? 0]?.name
  return `opens ${app ?? PLACES[name] ?? `the ${name} settings`}`
}

export class Tile {
  /**
   * `read` gets the design once it is needed. `sharp` is for a tile that is shown larger than it is laid out,
   * and `isGuest` for a drawing that anybody can have made.
   */
  constructor({ read, design, label, sharp = 1, tappable = true, isGuest = false }) {
    this.element = document.createElement('div')
    this.element.className = 'tile'
    this.element.tile = this
    this.canvas = this.element.appendChild(document.createElement('canvas'))
    this.canvas.setAttribute('role', 'img')
    this.canvas.setAttribute('aria-label', label ?? design?.name ?? '')
    Object.assign(this, { read, design, sharp, tappable, trials: isGuest ? 2 : 0, counts: {}, answers: {}, card: 0, since: null, last: 0, context: this.canvas.getContext('2d') })
    tiles.add(this)
    watcher.observe(this.element)
    sizes.observe(this.element)
    if (design) this.shape()
  }

  shape() {
    const [width, height] = this.design.size
    this.element.style.aspectRatio = `${width} / ${height}`
    this.element.classList.toggle('large', width > 300 && height > 300)
    this.element.style.setProperty('--round', `${(24 / width) * 100}% / ${(24 / height) * 100}%`)
  }

  /** The design is only fetched once the tile comes near. */
  async seen(isVisible) {
    if (!isVisible) return
    if (!this.design && this.read) {
      const design = await this.read().catch(() => null)
      if (!design) return this.fail()
      if (!this.design) this.show(design)
    }
    await fonts
    this.compile()
  }

  show(design, { entering = true } = {}) {
    this.design = design
    this.shape()
    Object.assign(this, { counts: {}, answers: {}, card: 0 })
    if (entering) this.since = null
    this.resize()
    this.compile()
    if (!this.isBroken) this.touch()
  }

  /** A drawing that is still growing does not come in again with every shape. */
  grow(design) {
    this.design = design
    this.since ??= clock - 1000
    this.entering = false
    this.compile()
  }

  resize() {
    const { width, height } = this.element.getBoundingClientRect()
    const layout = this.element.offsetWidth || width
    if (!layout) return
    const density = Math.min(devicePixelRatio || 1, 2) * this.sharp
    const [w, h] = [Math.round(layout * density), Math.round((this.element.offsetHeight || height) * density)]
    if (this.canvas.width === w && this.canvas.height === h) return
    this.canvas.width = w
    this.canvas.height = h
    this.dirty = true
  }

  /** The design that is on top, which for a stack is one of several. */
  get top() {
    const { stack } = this.design
    return stack ? stack[this.card % stack.length] : this.design
  }

  /** What was counted and filled in is kept for each card of a stack. */
  own(kept) {
    return this.design.stack ? (kept[this.card % this.design.stack.length] ??= {}) : kept
  }

  get data() {
    const design = this.top
    const now = world.now()
    const data = sampleData(design, { now, sky: world.sky, night: world.night, battery: world.battery, charging: world.charging, phone: world.phone }, this.own(this.answers))
    for (const [name, value] of Object.entries(this.own(this.counts))) {
      const history = [...(data[name].history ?? [0]).slice(0, -1), value]
      data[name] = counted(design.data[name].goal, history)
    }
    return data
  }

  compile(how) {
    if (!this.design || this.isBroken) return
    try {
      this.prepare(how)
    } catch {
      this.fail()
    }
  }

  /** What has a mistake in it must not stop the others. */
  fail() {
    this.isBroken = true
    this.painter = null
    this.element.classList.add('broken')
    this.element.dispatchEvent(new Event('broken'))
  }

  prepare({ before = {}, entering = this.since === null && this.entering !== false, isNew = false } = {}) {
    const [width, height] = this.design.size
    const { stack, name } = this.design
    const data = this.data
    const card = stack && { index: this.card % stack.length, count: stack.length, name, isNew }
    this.painter = new Painter(this.top, { width, height, data, before, entering, card, dark: world.night, now: world.now(), feels: world.feels })
    this.element.classList.toggle('clear', this.painter.isSeeThrough)
    // Something else is drawn once a timer has run out.
    this.ends = Math.min(...Object.entries(this.top.data ?? {}).map(([name, { type }]) => (['timer', 'music'].includes(type) && data[name].end) || Infinity))
    this.dirty = true
  }

  uses(...types) {
    return this.design && Object.values(this.top.data ?? {}).some((source) => types.includes(source.type))
  }

  /**
   * The browser draws later than it is told to, unless somebody asks for a dot of the picture. If that takes long, it is tried
   * once more, as it looks when everything has come in, and that picture stays if it takes long again, so that the page can go on.
   */
  tryOut() {
    const from = performance.now()
    this.draw()
    this.context.getImageData(0, 0, 1, 1)
    this.isStill = performance.now() - from > SLOW
    this.trials = this.isStill ? this.trials - 1 : 0
    this.dirty = this.trials > 0
  }

  draw() {
    if (!this.painter || !this.canvas.width) return
    if (Date.now() >= this.ends) this.compile({ entering: false })
    this.since ??= clock
    this.dirty = false
    const c = this.context
    c.reset()
    c.scale(this.canvas.width / this.design.size[0], this.canvas.height / this.design.size[1])
    this.painter.draw(c, world.now().getTime(), world.paused || this.isStill ? 1000 : clock - this.since, clock % 3600)
  }

  /** Does what the place that was tapped is for. Returns what to say about it, or null if there is nothing to tap there. */
  tap(x, y) {
    const area = this.painter?.taps.findLast((it) => x >= it.left && y >= it.top && x <= it.left + it.width && y <= it.top + it.height)
    if (!area) return null
    const { data: sources = {} } = this.top
    const data = this.data
    const [counts, answers] = [this.own(this.counts), this.own(this.answers)]
    const before = {}
    const said = { label: area.label }
    let isNew = false
    for (const [act, name, by] of area.orders) {
      const type = sources[name]?.type
      if (name === 'card' && this.design.stack) {
        this.card++
        isNew = true
        said.label = this.top.name
      } else if (act in COUNTS && type === 'counter') {
        const { value } = data[name]
        before[name] ??= value
        counts[name] = COUNTS[act](counts[name] ?? value, by)
        if (area.orders.length === 1) said.value = counts[name]
      } else if (type === 'timer') {
        answers[name] = turn(sources[name], answers[name] ?? example(sources[name], world.now()), act)
        before[name] = 0
      } else if (act === 'tick' && type === 'list') {
        answers[name] = tick(answers[name] ?? example(sources[name], world.now()), Number(by ?? 0))
        before[name] = 0
      } else if (act in SWITCHES) {
        world.set({ phone: { ...world.phone, ...SWITCHES[act]({ torch: 0, ringer: 'ring', volume: 60, playing: 1, ...world.phone }, name) } })
      } else {
        said.opens = opens([act, name, by], data)
      }
    }
    if (said.opens) return said
    if (isNew || Object.keys(before).length) this.since = clock
    this.compile({ before, entering: false, isNew })
    this.draw()
    return said
  }

  /** Turns a stack to its next card. */
  next() {
    const dots = this.painter?.taps.at(-1)
    if (!this.design?.stack || !dots) return
    this.tap(dots.left + dots.width / 2, dots.top + dots.height / 2)
    this.label()
  }

  touch() {
    if (!this.tappable) return
    if (!this.touched) {
      this.touched = true
      this.said = document.createElement('span')
      this.said.className = 'said'
      this.said.setAttribute('role', 'status')
      this.buttons = document.createElement('div')
      this.element.append(this.said, this.buttons)
      this.element.addEventListener('click', (event) => {
        if (event.target.closest('button')) return
        const box = this.element.getBoundingClientRect()
        const [width, height] = this.design.size
        this.act(((event.clientX - box.left) / box.width) * width, ((event.clientY - box.top) / box.height) * height)
      })
    }
    // The same for a keyboard: a button for each place that can be tapped.
    this.compile()
    this.element.classList.toggle('tappable', this.painter.taps.length > 0)
    this.label()
  }

  act(x, y) {
    const done = this.tap(x, y)
    if (!done) return
    this.said.classList.toggle('shown', !!done.opens)
    this.said.textContent = done.opens ? `On your phone this ${done.opens}` : done.value === undefined ? done.label : `${done.label}: ${done.value}`
    clearTimeout(this.quiet)
    this.quiet = setTimeout(() => this.said.classList.remove('shown'), 2200)
    animate(this.element, { scale: [0.965, 1] }, { type: 'spring', stiffness: 520, damping: 14 })
    this.label()
  }

  /** Taps can lead to others, such as the next card or a field of a game. Whichever button is in use stays where it is. */
  label() {
    const [width, height] = this.design.size
    const taps = this.painter?.taps ?? []
    while (this.buttons.children.length > taps.length) this.buttons.lastChild.remove()
    taps.forEach((area, i) => {
      let button = this.buttons.children[i]
      if (!button) {
        button = Object.assign(document.createElement('button'), { type: 'button', className: 'tap' })
        button.addEventListener('click', () => this.act(...button.middle))
        this.buttons.append(button)
      }
      button.setAttribute('aria-label', area.label)
      // The last one is on top, and could cover the middle of a larger one below it. So the click goes to a place that is its own.
      button.middle = this.free(area, taps.slice(i + 1))
      Object.assign(button.style, { left: `${(area.left / width) * 100}%`, top: `${(area.top / height) * 100}%`, width: `${(area.width / width) * 100}%`, height: `${(area.height / height) * 100}%` })
    })
  }

  free(area, above) {
    const covers = (x, y) => above.some((it) => x >= it.left && y >= it.top && x <= it.left + it.width && y <= it.top + it.height)
    for (const down of [0.5, 0.1, 0.9, 0.3, 0.7]) {
      for (const across of [0.5, 0.1, 0.9, 0.3, 0.7]) {
        const place = [area.left + area.width * across, area.top + area.height * down]
        if (!covers(...place)) return place
      }
    }
    return [area.left + area.width / 2, area.top + area.height / 2]
  }

  remove() {
    watcher.unobserve(this.element)
    sizes.unobserve(this.element)
    tiles.delete(this)
    visible.delete(this)
    this.element.remove()
  }
}

/** Lifts a widget a little while the pointer is over it. */
export function lively(element) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return
  hover(element, () => {
    animate(element, { y: -6 }, { type: 'spring', stiffness: 380, damping: 18 })
    return () => animate(element, { y: 0 }, { type: 'spring', stiffness: 300, damping: 20 })
  })
  press(element, () => {
    animate(element, { scale: 0.97 }, { type: 'spring', stiffness: 600, damping: 30 })
    return () => animate(element, { scale: 1 }, { type: 'spring', stiffness: 420, damping: 14 })
  })
  // Motion lets the keyboard stop here, but what can be tapped has buttons of its own.
  element.removeAttribute('tabindex')
}

let before = start
function frame(time) {
  requestAnimationFrame(frame)
  const passed = Math.min(time - before, 100) / 1000
  before = time
  if (!world.paused) {
    clock += passed
    world.feel(passed)
  }
  // Whoever has waited longest goes first. When there are too many for one frame, all of them move a little less often.
  const waiting = [...visible].filter((tile) => tile.painter && (tile.dirty || !(world.paused || tile.isStill))).sort((a, b) => a.last - b.last)
  const begun = performance.now()
  for (const tile of waiting) {
    if (time - tile.last < FRAME * 0.9 && !tile.dirty) break
    try {
      if (tile.trials) tile.tryOut()
      else tile.draw()
    } catch {
      tile.fail()
    }
    tile.last = time
    if (performance.now() - begun > BUDGET) break
  }
}
requestAnimationFrame(frame)
setInterval(() => world.paused && visible.forEach((tile) => (tile.dirty = true)), 20_000)

let hour = null
world.onChange((changed, turned) => {
  const now = Math.floor(world.dayMinutes / 60)
  const types = [
    ...(['battery', 'charging', 'phone'].some((it) => changed.includes(it)) ? ['device'] : []),
    ...(changed.includes('sky') || turned ? ['weather'] : []),
    ...(changed.includes('minutes') && hour !== now ? ['calendar'] : []),
  ]
  hour = now
  for (const tile of tiles) {
    tile.dirty = true
    if (tile.design && (turned || (types.length && tile.uses(...types)))) tile.compile({ entering: false })
  }
})
