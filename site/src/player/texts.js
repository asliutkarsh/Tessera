// Numbers and dates as text, with the patterns that Android uses: core/…/motion/Texts.kt.
import { MISSING } from './formula.js'

const LOCALE = 'en-GB'
const named = (options) => {
  const format = new Intl.DateTimeFormat(LOCALE, options)
  return (date) => format.format(date)
}
const weekday = named({ weekday: 'long' })
const month = named({ month: 'long' })
const pad = (value, length) => String(value).padStart(length, '0')
const dayOfYear = (date) => Math.round((Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()) - Date.UTC(date.getFullYear(), 0, 0)) / 864e5)

const LETTERS = {
  y: (date, n) => (n === 2 ? pad(date.getFullYear() % 100, 2) : pad(date.getFullYear(), n)),
  u: (date, n) => (n === 2 ? pad(date.getFullYear() % 100, 2) : pad(date.getFullYear(), n)),
  M: (date, n) => (n < 3 ? pad(date.getMonth() + 1, n) : n === 3 ? month(date).slice(0, 3) : n === 4 ? month(date) : month(date)[0]),
  L: (date, n) => LETTERS.M(date, n),
  d: (date, n) => pad(date.getDate(), n),
  D: (date, n) => pad(dayOfYear(date), n),
  E: (date, n) => (n < 4 ? weekday(date).slice(0, 3) : n === 4 ? weekday(date) : weekday(date)[0]),
  e: (date, n) => (n < 3 ? pad(((date.getDay() + 6) % 7) + 1, n) : LETTERS.E(date, n)),
  H: (date, n) => pad(date.getHours(), n),
  h: (date, n) => pad(((date.getHours() + 11) % 12) + 1, n),
  m: (date, n) => pad(date.getMinutes(), n),
  s: (date, n) => pad(date.getSeconds(), n),
  a: (date) => (date.getHours() < 12 ? 'AM' : 'PM'),
}

export const isDatePattern = (pattern) => /\p{L}/u.test(pattern) && !/[0#]/.test(pattern)

/** The time of day as people here write it, but without AM and PM, which there is rarely room for. */
export const CLOCK = new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hour12 ? 'h:mm' : 'HH:mm'

export function formatDate(date, pattern) {
  if (pattern === 'time') pattern = CLOCK
  return pattern.replace(/''|'((?:[^']|'')*)'|([A-Za-z])\2*/g, (found, quoted, letter) => {
    if (found === "''") return "'"
    if (!letter) return quoted.replaceAll("''", "'")
    return (LETTERS[letter] ?? (() => found))(date, found.length)
  })
}

/** ISO dates and times, and numbers since 1970 in seconds or milliseconds. */
export function readDate(value) {
  if (typeof value === 'number') return new Date(value < 1e11 ? value * 1000 : value)
  if (typeof value !== 'string') return null
  const text = value.trim()
  const date = new Date(/^\d{4}-\d\d-\d\d$/.test(text) ? `${text}T00:00` : text)
  return Number.isNaN(date.getTime()) ? null : date
}

const patterns = new Map()

/** A pattern such as `0`, `00`, `0.0`, `#,##0` or `0 km`. */
export function formatNumber(value, pattern) {
  if (!Number.isFinite(value)) return MISSING
  const text = pattern ?? '0.##'
  let format = patterns.get(text)
  if (!format) {
    const [, before, core, after] = /^((?:'[^']*'|[^#0.,'])*)([#0.,]*)(.*)$/.exec(text)
    const [whole, part = ''] = core.split('.')
    const plain = (words) => words.replace(/'([^']*)'/g, '$1')
    const numbers = new Intl.NumberFormat(LOCALE, {
      useGrouping: whole.includes(','),
      minimumIntegerDigits: Math.max((whole.match(/0/g) ?? []).length, 1),
      minimumFractionDigits: (part.match(/0/g) ?? []).length,
      maximumFractionDigits: part.length,
    })
    const by = /%/.test(before + after) ? 100 : 1
    patterns.set(text, (format = (number) => {
      const digits = numbers.format(Math.abs(number * by))
      return (number < 0 && /[1-9]/.test(digits) ? '-' : '') + plain(before) + digits + plain(after)
    }))
  }
  return format(value)
}
