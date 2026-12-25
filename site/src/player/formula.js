// The formulas of a Tessera drawing: `sin(t * 2) * 6 + 80`, `w.now.temp > 25 ? 1 : 0.4`.
// The same language as core/src/main/kotlin/dev/tessera/core/motion/Formula.kt, worked out for every frame.
//
// A value is a number, a string, an object or list from the data, or undefined when it has not arrived.

const LEVELS = [['||'], ['&&'], ['==', '!='], ['<=', '>=', '<', '>'], ['+', '-'], ['*', '/', '%']]
const CONSTANTS = { pi: Math.PI, PI: Math.PI, tau: 2 * Math.PI, true: 1, false: 0 }
const LISTS = new Set(['min', 'max', 'sum', 'average'])
const NUMBER = /(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?/y
const NAME = /[A-Za-z_$][A-Za-z0-9_]*/y

export const MISSING = '–'
/** The same limits as in the app. A drawing can come from anybody, and must not keep the page busy. */
const MAX_DEPTH = 100
const MAX_PARTS = 400
/** Two texts that are put together again and again double every time. */
const MAX_TEXT = 5000
const MAX_ENTRIES = 1000

const finite = (x) => (Number.isFinite(x) ? x : 0)
export const number = (value) => {
  if (typeof value === 'number') return value
  if (value === undefined || value === null) return 0
  if (typeof value === 'boolean') return value ? 1 : 0
  return finite(Number.parseFloat(value))
}
export const isTrue = (value) => {
  if (typeof value === 'number') return value > 0
  if (typeof value === 'string') return value !== ''
  if (Array.isArray(value)) return value.length > 0
  return value !== undefined && value !== null && value !== false
}
export const random = (seed) => {
  const x = Math.sin(seed * 12.9898 + 78.233) * 43758.5453
  return x - Math.floor(x)
}

const clamp = (x, low, high) => Math.min(Math.max(x, low), high)
const fract = (x) => x - Math.floor(x)
const ease = (x) => ((x = clamp(x, 0, 1)), x * x * (3 - 2 * x))
const easeOut = (x) => 1 - (1 - clamp(x, 0, 1)) ** 3
const truth = (condition) => (condition ? 1 : 0)

const MATHS = {
  '+': [2, (a, b) => a + b],
  '-': [2, (a, b) => a - b],
  '*': [2, (a, b) => a * b],
  '/': [2, (a, b) => (b === 0 ? 0 : a / b)],
  '%': [2, (a, b) => a - b * Math.floor(b === 0 ? 0 : a / b)],
  mod: [2, (a, b) => a - b * Math.floor(b === 0 ? 0 : a / b)],
  '<': [2, (a, b) => truth(a < b)],
  '>': [2, (a, b) => truth(a > b)],
  '<=': [2, (a, b) => truth(a <= b)],
  '>=': [2, (a, b) => truth(a >= b)],
  '==': [2, (a, b) => truth(Math.abs(a - b) <= 1e-4)],
  '!=': [2, (a, b) => truth(Math.abs(a - b) > 1e-4)],
  '&&': [2, (a, b) => truth(a > 0 && b > 0)],
  '||': [2, (a, b) => truth(a > 0 || b > 0)],
  '!': [1, (a) => truth(a <= 0)],
  sin: [1, Math.sin], cos: [1, Math.cos], tan: [1, Math.tan], asin: [1, Math.asin], acos: [1, Math.acos], atan: [1, Math.atan], atan2: [2, Math.atan2],
  sqrt: [1, Math.sqrt], pow: [2, Math.pow], abs: [1, Math.abs], sign: [1, Math.sign], exp: [1, Math.exp], ln: [1, Math.log],
  floor: [1, Math.floor], ceil: [1, Math.ceil], round: [1, (x) => Math.floor(x + 0.5)],
  rad: [1, (x) => (x * Math.PI) / 180], deg: [1, (x) => (x * 180) / Math.PI],
  clamp: [3, clamp], fract: [1, fract],
  mix: [3, (a, b, share) => a + (b - a) * share], lerp: [3, (a, b, share) => a + (b - a) * share],
  smoothstep: [3, (a, b, x) => ease(b === a ? 0 : (x - a) / (b - a))],
  ease: [1, ease], easeInOut: [1, ease], easeIn: [1, (x) => clamp(x, 0, 1) ** 3], easeOut: [1, easeOut],
  spring: [1, (x) => ((x = clamp(x, 0, 1)), 1 - Math.exp(-6 * x) * Math.cos(9 * x))],
  pingpong: [1, (x) => 1 - Math.abs(2 * fract(x) - 1)],
  pulse: [1, (x) => 0.5 - 0.5 * Math.cos(2 * Math.PI * x)],
}

function overList(name, list, key) {
  const numbers = (Array.isArray(list) ? list.slice(0, MAX_ENTRIES) : [])
    .map((entry) => (key === undefined ? entry : entry?.[key]))
    .filter((x) => typeof x === 'number' || typeof x === 'string')
    .map(number)
  if (!numbers.length) return undefined
  if (name === 'min') return Math.min(...numbers)
  if (name === 'max') return Math.max(...numbers)
  const sum = numbers.reduce((a, b) => a + b, 0)
  return name === 'sum' ? sum : sum / numbers.length
}

/** Each part of a formula: `of` works it out, `known` says whether all of its data is there, `moves` whether it changes with time. */
class Parser {
  constructor(text, functions) {
    this.text = text
    this.functions = functions
    this.at = 0
    this.parts = 0
    this.depth = 0
    /** How much there is to work out, where a list counts for more. */
    this.work = 0
  }

  parse() {
    const node = this.choice()
    this.space()
    if (this.at < this.text.length) this.fail()
    return Object.assign(node, { work: this.work + this.parts })
  }

  fail() {
    throw new Error(`There is a mistake in the formula "${this.text.slice(0, 80)}" at ${this.at}`)
  }

  space() {
    while (/\s/.test(this.text[this.at] ?? '')) this.at++
  }

  take(symbol) {
    this.space()
    if (!this.text.startsWith(symbol, this.at)) return false
    this.at += symbol.length
    return true
  }

  need(symbol) {
    if (!this.take(symbol)) this.fail()
  }

  match(expression) {
    expression.lastIndex = this.at
    const found = expression.exec(this.text)?.[0]
    if (found) this.at += found.length
    return found
  }

  choice() {
    if (++this.depth > MAX_DEPTH) this.fail()
    const node = this.choose()
    this.depth--
    return node
  }

  choose() {
    const condition = this.binary(0)
    if (!this.take('?')) return condition
    const yes = this.choice()
    this.need(':')
    const no = this.choice()
    return {
      of: (scope) => (isTrue(condition.of(scope)) ? yes : no).of(scope),
      known: (scope) => (isTrue(condition.of(scope)) ? yes : no).known(scope),
      moves: (scope) => condition.moves(scope) || (isTrue(condition.of(scope)) ? yes : no).moves(scope),
    }
  }

  binary(level) {
    if (level === LEVELS.length) return this.unary()
    let left = this.binary(level + 1)
    for (;;) {
      const symbol = LEVELS[level].find((it) => this.take(it))
      if (!symbol) return left
      left = this.call(symbol, [left, this.binary(level + 1)])
    }
  }

  unary() {
    if (++this.parts > MAX_PARTS) this.fail()
    if (this.take('-')) return this.call('-', [literal(0), this.unary()])
    if (this.take('+')) return this.unary()
    if (this.take('!')) return this.call('!', [this.unary()])
    return this.member(this.primary())
  }

  member(node) {
    for (;; this.work++) {
      if (this.take('.')) {
        this.space()
        node = member(node, literal(this.match(NAME) ?? this.fail()))
      } else if (this.take('[')) {
        node = member(node, this.choice())
        this.need(']')
      } else {
        return node
      }
    }
  }

  primary() {
    this.space()
    const char = this.text[this.at] ?? this.fail()
    if (char === '(') {
      this.at++
      const node = this.choice()
      this.need(')')
      return node
    }
    if (char === "'" || char === '"') {
      const end = this.text.indexOf(char, this.at + 1)
      if (end < 0) this.fail()
      const text = this.text.slice(this.at + 1, end)
      this.at = end + 1
      return literal(text)
    }
    if (/[\d.]/.test(char)) return literal(Number(this.match(NUMBER) ?? this.fail()))
    const name = this.match(NAME) ?? this.fail()
    if (!this.take('(')) return Object.hasOwn(CONSTANTS, name) ? literal(CONSTANTS[name]) : variable(name)
    const list = []
    if (!this.take(')')) {
      do list.push(this.choice())
      while (this.take(','))
      this.need(')')
    }
    return this.call(name, list)
  }

  call(name, list) {
    const all = { known: (scope) => list.every((it) => it.known(scope)), moves: (scope) => list.some((it) => it.moves(scope)) }
    const own = this.functions[`${name}/${list.length}`]
    if (own) return { known: () => true, moves: () => name === 'until' || name === 'since' || name === 'clock', of: (scope) => own(...list.map((it) => it.of(scope))) }
    if (name === 'has' && list.length === 1) return { known: () => true, moves: () => false, of: (scope) => truth(list[0].of(scope) !== undefined) }
    if (name === 'len') return { known: () => true, moves: () => false, of: (scope) => size(list[0].of(scope)) }
    if (name === 'rnd') {
      if (list.length === 1) return { ...all, of: (scope) => random(number(list[0].of(scope))) }
      return { ...all, of: (scope) => ((a, b, share) => a + (b - a) * share)(number(list[1].of(scope)), number(list[2].of(scope)), random(number(list[0].of(scope)))) }
    }
    if ((name === 'min' || name === 'max') && list.length === 3) {
      return { ...all, of: (scope) => Math[name](...list.map((it) => number(it.of(scope)))) }
    }
    const [count, maths] = MATHS[name] ?? [0]
    const numbers = maths && count === list.length ? this.numbers(maths, list) : null
    if (LISTS.has(name) && list.length <= 2) {
      this.work += 50
      const plain = (scope) => {
        const first = list[0].of(scope)
        if (typeof first === 'object' || (first === undefined && (list.length === 1 || typeof list[1].of(scope) === 'string'))) return overList(name, first, list[1]?.of(scope))
        return Math[name](number(first), number(list[1].of(scope)))
      }
      return { of: plain, moves: all.moves, known: (scope) => (typeof list[0].of(scope) === 'object' ? plain(scope) !== undefined : all.known(scope)) }
    }
    if (!numbers) this.fail()
    if (name !== '+' && name !== '==' && name !== '!=') return { ...all, of: numbers }
    const [left, right] = list
    return {
      ...all,
      of: (scope) => {
        const a = left.of(scope)
        const b = right.of(scope)
        if (typeof a !== 'string' && typeof b !== 'string') return maths(number(a), number(b))
        const text = (value, node) => (typeof value === 'string' ? value : typeof value === 'number' && node.known(scope) ? String(value) : name === '+' ? MISSING : '')
        if (name === '+') return (text(a, left) + text(b, right)).slice(0, MAX_TEXT)
        return truth((text(a, left) === text(b, right)) === (name === '=='))
      },
    }
  }

  numbers(maths, list) {
    const [a, b, c] = list
    if (list.length === 1) return (scope) => finite(maths(number(a.of(scope))))
    if (list.length === 2) return (scope) => finite(maths(number(a.of(scope)), number(b.of(scope))))
    return (scope) => finite(maths(number(a.of(scope)), number(b.of(scope)), number(c.of(scope))))
  }
}

const size = (value) => (value === undefined ? 0 : typeof value === 'object' ? (value.length ?? Object.keys(value).length) : typeof value === 'string' ? value.length : 0)
const literal = (value) => ({ of: () => value, known: () => true, moves: () => false })

const variable = (name) => ({
  of: (scope) => {
    const value = scope[name]
    return value instanceof Named ? value.of() : value
  },
  known: (scope) => (scope[name] instanceof Named ? scope[name].known() : scope[name] !== undefined),
  moves: (scope) => scope[name] instanceof Named && scope[name].moves(),
})

const member = (of, key) => ({
  of: (scope) => {
    const parent = of.of(scope)
    if (parent === undefined || parent === null) return undefined
    const at = key.of(scope)
    const found = Array.isArray(parent) ? parent[Math.trunc(at < 0 ? parent.length + at : at)] : typeof parent === 'object' && Object.hasOwn(parent, at) ? parent[at] : undefined
    return found === null ? undefined : typeof found === 'boolean' ? truth(found) : found
  },
  known(scope) {
    return this.of(scope) !== undefined
  },
  moves: () => false,
})

/** A name that stands for something that is worked out, but only once in a frame. */
export class Named {
  constructor(frame, node, scope) {
    Object.assign(this, { frame, node, scope, last: -1, value: undefined, asked: -1, isKnown: false, moving: undefined })
  }

  of() {
    if (this.last !== this.frame.number) {
      this.value = this.node.of(this.scope)
      this.last = this.frame.number
    }
    return this.value
  }

  known() {
    if (this.asked !== this.frame.number) {
      this.isKnown = this.node.known(this.scope)
      this.asked = this.frame.number
    }
    return this.isKnown
  }

  moves() {
    return (this.moving ??= this.node.moves(this.scope))
  }
}

const parsed = new Map()

/** `functions` are those of the drawing itself, such as `date/1`. */
export function formula(text, functions) {
  let known = parsed.get(functions)
  if (!known) parsed.set(functions, (known = new Map()))
  let node = known.get(text)
  if (!node) known.set(text, (node = new Parser(text, functions).parse()))
  return node
}
