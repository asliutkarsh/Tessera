import { example, isOwn, seen } from './own.js'

// What a widget shows before it knows better: the same invented data as in the app (Source.sampleData in core).

const HOUR = 36e5
const iso = (date) => {
  const offset = -date.getTimezoneOffset()
  const two = (n) => String(Math.trunc(Math.abs(n))).padStart(2, '0')
  const local = new Date(date.getTime() + offset * 6e4).toISOString()
  return local.slice(0, 19) + (offset ? `${offset < 0 ? '-' : '+'}${two(offset / 60)}:${two(offset % 60)}` : 'Z')
}
const at = (now, days, hour, minute = 0) => new Date(now.getFullYear(), now.getMonth(), now.getDate() + days, hour, minute)
const day = (now, days) => iso(at(now, days, 12)).slice(0, 10)

const SKY = {
  clear: ['Mostly clear', '🌤️'], partly: ['Partly cloudy', '⛅'], cloudy: ['Cloudy', '☁️'], fog: ['Fog', '🌫️'], drizzle: ['Drizzle', '🌦️'],
  rain: ['Light rain', '🌧️'], snow: ['Snow', '🌨️'], storm: ['Thunderstorm', '⛈️'],
}
const sky = (kind) => ({ text: SKY[kind][0], icon: SKY[kind][1], sky: kind })
const TEMPERATURES = { clear: 21.4, partly: 19.2, cloudy: 16.8, fog: 9.1, drizzle: 14.3, rain: 12.6, snow: -2.4, storm: 18.9 }

function weather({ place }, { now, sky: kind = 'clear', night = false }) {
  const usual = kind === 'clear'
  return {
    place: place.split(',')[0].trim(),
    now: { temp: TEMPERATURES[kind], feels: usual ? 22 : TEMPERATURES[kind] - 1.8, humidity: 58, wind: 9.7, ...sky(kind), night: night ? 1 : 0 },
    today: { high: usual ? 26 : TEMPERATURES[kind] + 4, low: usual ? 14 : TEMPERATURES[kind] - 6, rain: 40, sunrise: iso(at(now, 0, 6, 42)), sunset: iso(at(now, 0, 18, 8)) },
    days: [[26, 14, 40, 'clear'], [27.1, 14.6, 10, 'partly'], [25.3, 15.2, 20, 'cloudy'], [23.8, 13.9, 75, 'rain'], [24.4, 13.1, 55, 'rain'], [26.2, 13.4, 10, 'partly'], [27.5, 14.2, 0, 'clear']]
      .map(([high, low, rain, kind], i) => ({ date: day(now, i), high, low, rain, ...sky(kind), ...(i === 4 && { text: 'Light showers', icon: '🌦️' }), ...(i === 6 && { text: 'Clear', icon: '☀️' }) })),
    hours: Array.from({ length: 24 }, (_, i) => {
      const hour = 9 + i
      const wet = hour % 24 >= 15 && hour % 24 <= 19
      return { time: iso(at(now, 0, hour)), temp: Math.round(200 - 60 * Math.cos(((hour - 3) * Math.PI) / 12)) / 10, rain: wet ? 40 : 5, icon: wet ? '🌧️' : hour % 24 >= 7 && hour % 24 <= 18 ? '🌤️' : '🌙', sky: wet ? 'rain' : 'clear' }
    }),
  }
}

/** `history` has the newest count last. */
export function counted(goal, history) {
  const value = history.at(-1)
  const done = (count) => (goal ? count >= goal : count > 0)
  let best = 0
  let run = 0
  history.forEach((count) => {
    run = done(count) ? run + 1 : 0
    best = Math.max(best, run)
  })
  const streak = (list) => list.length - 1 - list.findLastIndex((count) => !done(count))
  return { value, ...(goal && { goal, left: Math.max(goal - value, 0) }), streak: done(value) ? streak(history) : streak(history.slice(0, -1)), best, history }
}

function counter({ goal, resets = 'daily', sample }) {
  const target = goal ?? (resets === 'never' ? 20 : 3)
  const share = (of) => (target >= 1 ? Math.round(target * of) : target * of)
  const history = resets === 'never' ? [share(0.6)] : [0.4, 1, 0.7, 1, 1.2, 1, 1, 0.6].map(share)
  return counted(goal, sample === undefined ? history : [...history.slice(0, -1), sample])
}

function calendar({ days = 2 }, { now }) {
  const soon = new Date(Math.floor(now.getTime() / HOUR) * HOUR + (now.getMinutes() < 25 ? 60 : 90) * 6e4)
  const event = (title, start, minutes, location, calendar) => ({
    title, start: iso(start), end: iso(new Date(start.getTime() + minutes * 6e4)), allDay: 0, ...(location && { location }), calendar,
  })
  const events = [
    event('Lunch with Sam', soon, 60, 'Corner Cafe', 'Personal'),
    event('Team call', new Date(soon.getTime() + 150 * 6e4), 30, null, 'Work'),
    event('Dentist', at(now, 1, 15, 15), 45, '12 High Street', 'Personal'),
  ].filter((it, i) => i === 0 || days > 1 || (i === 1 && it.start.slice(0, 10) === day(now, 0)))
  return { next: events[0], events }
}

const feed = (_, { now }) => ({
  title: 'Example news',
  link: 'https://example.com/',
  items: ['A quiet week for the weather', 'Library opens on Sundays', 'New train line starts in spring', 'How to grow tomatoes on a balcony'].map((title, i) => ({
    title, link: `https://example.com/${i + 1}`, date: iso(at(now, -i, 8, 30)), summary: 'The first lines of the article, as plain text.', author: i % 2 ? 'Sam Example' : 'Ada Example',
  })),
})

const SOURCES = {
  weather, counter, calendar, feed,
  steps: ({ goal }) => counted(goal, [6240, 8815, 9120, 7431, 10372, 8054, 5268]),
  device: (_, { now, battery = 81, charging = false, phone = {} }) => ({
    battery: { level: battery, charging: charging ? 1 : 0, temperature: 31 }, alarm: { next: at(now, 1, 7).getTime() },
    storage: { used: 86, free: 42, total: 128 }, memory: { used: 5.1, free: 2.9, total: 8 },
    network: 'wifi', ringer: 'ring', volume: 60, playing: 1, torch: 0, model: 'Pixel 10', android: '16', ...phone,
  }),
  rest: ({ sample }) => sample,
}

/**
 * The data of every source of a design. `world` has the time, and perhaps `sky`, `night`, `battery`, `charging` and what is different on the `phone`.
 * `answers` has what was filled in, by the name of the source.
 */
export function sampleData(design, world, answers = {}) {
  const read = (name, source) => (isOwn(source) ? seen(source, answers[name] ?? example(source, world.now), world.now) : SOURCES[source.type]?.(source, world))
  return Object.fromEntries(Object.entries(design.data ?? {}).map(([name, source]) => [name, read(name, source)]))
}
