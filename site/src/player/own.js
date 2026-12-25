// What somebody fills in or sets going for a widget, such as a list or a timer: core/…/Own.kt.
import { readDate } from './texts.js'

const APPS = ['Phone', 'Messages', 'Camera', 'Music', 'Maps', 'Mail', 'Calendar', 'Browser', 'Photos', 'Notes', 'Clock', 'Shop']
const PEOPLE = ['Maya Rao', 'Sam Lee', 'Mum', 'Noah Kim', 'Zoe Ortiz', 'Dad', 'Ines Costa', 'Omar Aziz', 'Lena Berg', 'Ravi Shah', 'Emma Hill', 'Leo Marin']
const PHOTOS = 6
const some = (count, make) => Array.from({ length: Math.min(Math.max(count, 1), 12) }, (_, i) => make(i))
const items = (list) => ({ items: list, count: list.length })
const date = (day) => new Date(Date.UTC(day.getFullYear(), day.getMonth(), day.getDate()))
const days = (from, to) => Math.round((date(to) - date(from)) / 864e5)
const written = (day) => date(day).toISOString().slice(0, 10)

/** An example answer, for something that nobody has filled in yet. */
const EXAMPLES = {
  text: ({ sample }) => sample ?? 'Something to remember',
  list: ({ sample }) => (sample?.length ? sample : ['Water the plants', 'Call the dentist', 'Buy oranges', 'Finish the book']).map((text, i) => ({ text, done: i === 0 })),
  date: ({ sample }, now) => (readDate(sample) ? sample : written(new Date(now.getFullYear(), now.getMonth(), now.getDate() + 47))),
  photos: ({ count = 1 }) => some(count, (i) => `sample:photo${(i % PHOTOS) + 1}`),
  apps: ({ count = 4 }) => some(count, (i) => ({ name: APPS[i], app: `sample:${APPS[i].toLowerCase()}` })),
  contacts: ({ count = 1 }) => some(count, (i) => ({ name: PEOPLE[i] })),
  // A good third of it has gone by, and it is running.
  timer: (source) => ({ since: Date.now() - Math.trunc((seconds(source) ?? 780) * 420), before: 0, rounds: 2 }),
}

/** What a drawing sees of an answer. */
const SEEN = {
  text: (_, value) => ({ value }),
  list: (_, lines) => {
    const done = lines.filter((it) => it.done).length
    return { ...items(lines.map(({ text, done }) => ({ text, done: done ? 1 : 0 }))), done, left: lines.length - done }
  },
  date: (_, value, now) => {
    const day = readDate(value)
    let next = new Date(now.getFullYear(), day.getMonth(), day.getDate())
    if (days(now, next) < 0) next = new Date(now.getFullYear() + 1, day.getMonth(), day.getDate())
    const had = days(now, new Date(now.getFullYear(), day.getMonth(), day.getDate())) <= 0
    return { value: written(day), days: days(now, day), next: written(next), nextDays: days(now, next), years: Math.max(now.getFullYear() - day.getFullYear() - (had ? 0 : 1), 0) }
  },
  photos: (_, list) => items(list),
  apps: (_, list) => items(list.map(({ name, app }) => ({ name, icon: `icon:${app}`, glyph: `glyph:${app}` }))),
  contacts: (_, list) => items(list.map(({ name }) => ({ name, first: name.split(' ')[0], initials: name.split(' ').map((it) => it[0]).filter((_, i, all) => i === 0 || i === all.length - 1).join('').toUpperCase() }))),
  timer: (source, state) => {
    const total = seconds(source)
    const passed = gone(source, state)
    const isOver = total !== null && passed >= total
    const isRunning = state.since !== null && !isOver
    return {
      running: isRunning ? 1 : 0, passed, total: total ?? 0, left: total === null ? 0 : total - passed, done: isOver ? 1 : 0, rounds: state.rounds + (isOver ? 1 : 0),
      ...(isRunning && { start: state.since - state.before * 1000 }),
      ...(isRunning && total !== null && { end: state.since + (total - state.before) * 1000 }),
    }
  },
}

const seconds = ({ minutes }) => (minutes ? Math.min(Math.max(minutes, 1 / 60), 1440) * 60 : null)
const gone = (source, { since, before }) => Math.min(before + (since === null ? 0 : (Date.now() - since) / 1000), seconds(source) ?? Infinity)

export const isOwn = ({ type }) => type in SEEN
export const example = (source, now) => EXAMPLES[source.type](source, now)
export const seen = (source, answer, now) => SEEN[source.type](source, answer, now)
export const tick = (lines, index) => lines.map((line, i) => (i === index ? { ...line, done: !line.done } : line))

/** `change` is start, stop, toggle or reset. */
export function turn(source, state, change) {
  const passed = gone(source, state)
  const isOver = seconds(source) !== null && passed >= seconds(source)
  const isRunning = state.since !== null && !isOver
  const rounds = state.rounds + (isOver ? 1 : 0)
  if (change === 'reset') return { since: null, before: 0, rounds: 0 }
  if (change === 'stop' || (change === 'toggle' && isRunning)) return { since: null, before: isOver ? 0 : passed, rounds }
  return isRunning ? state : { since: Date.now(), before: isOver ? 0 : passed, rounds }
}
