// Colours as they are written in CSS, and `@name` for one that follows the wallpaper: core/…/motion/Colors.kt.

const NAMES = {
  transparent: [0, 0, 0, 0], white: [255, 255, 255, 1], black: [0, 0, 0, 1], red: [255, 0, 0, 1], green: [0, 128, 0, 1], blue: [0, 0, 255, 1],
  yellow: [255, 255, 0, 1], orange: [255, 165, 0, 1], gray: [128, 128, 128, 1], grey: [128, 128, 128, 1], gold: [255, 215, 0, 1],
  pink: [255, 192, 203, 1], purple: [128, 0, 128, 1],
}

const PALETTE = {
  primary: '#5B5BD6', primarySoft: '#D9D9FF', primaryDeep: '#23235C', second: '#6E6A86', secondSoft: '#E4E0F4', secondDeep: '#2B283D',
  third: '#D0608D', thirdSoft: '#FFD8E6', thirdDeep: '#50142F', paper: '#FAF8FF', ink: '#1B1A22',
}

const TONES = [10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900]
const SHADES = {
  primary: 'FBFCFF EDF0FF DBE1FF B4C5FE 87A9FF 628FEA 4275CD 195DB2 01468B 003063 001B3E', second: 'FBFCFF EDF0FF DBE1FF BEC5E5 A3AAC9 8890AE 6E7693 565D79 3E4660 273048 101B32',
  third: 'FEFBFF FDEBFF FAD7FF E7B6EE CA9BD1 AF81B6 94689B 794F81 603767 47214F 300A38', neutral: 'FBFCFF EEF0FA E0E2EC C4C6CF A9ABB4 8E9099 75777F 5C5E66 45464E 2E3037 1A1B22',
}
for (const [name, shades] of Object.entries(SHADES)) shades.split(' ').forEach((shade, i) => (PALETTE[`${name}${TONES[i]}`] = `#${shade}`))

const known = new Map()

/** Red, green, blue, and the opacity from 0 to 1. */
export function color(text) {
  let found = known.get(text)
  if (!found) known.set(text, (found = parse(text.trim())))
  return found
}

function parse(value) {
  if (value.startsWith('@')) {
    const [name, share = 100] = value.slice(1).split('/')
    const [r, g, b, a] = color(PALETTE[name] ?? fail(value))
    return [r, g, b, (a * Number(share)) / 100]
  }
  if (value.startsWith('#')) {
    let digits = value.slice(1)
    if (digits.length === 3 || digits.length === 4) digits = [...digits].map((it) => it + it).join('')
    if (!/^([\da-f]{6}|[\da-f]{8})$/i.test(digits)) fail(value)
    const part = (i) => Number.parseInt(digits.slice(i, i + 2), 16)
    return [part(0), part(2), part(4), digits.length === 8 ? part(6) / 255 : 1]
  }
  if (value.length > 100) fail(value.slice(0, 40))
  const parts = /^rgba?\(\s*([\d.]+)\s*[, ]\s*([\d.]+)\s*[, ]\s*([\d.]+)\s*(?:[,/]\s*([\d.]+%?)\s*)?\)$/.exec(value)
  if (parts) return [+parts[1], +parts[2], +parts[3], parts[4] === undefined ? 1 : parts[4].endsWith('%') ? Number.parseFloat(parts[4]) / 100 : +parts[4]]
  return NAMES[value.toLowerCase()] ?? fail(value)
}

function fail(value) {
  throw new Error(`"${value}" is not a colour`)
}

export const css = ([r, g, b, a]) => (a === 1 ? `rgb(${r} ${g} ${b})` : `rgb(${r} ${g} ${b} / ${a})`)

export function mix(from, to, by) {
  const share = Math.min(Math.max(by, 0), 1)
  return from.map((a, i) => (i === 3 ? a + (to[i] - a) * share : Math.trunc(a + (to[i] - a) * share)))
}

/**
 * The stops of a gradient. Android fades a colour out as it is, and a browser on its way to the other colour, which for `transparent` is black.
 * So pieces between colours of different opacity get stops in between.
 */
export function gradientStops(colors, stops) {
  const all = []
  colors.forEach((to, i) => {
    const at = stops ? stops[i] : i / (colors.length - 1)
    if (i > 0) {
      const from = colors[i - 1]
      const start = stops ? stops[i - 1] : (i - 1) / (colors.length - 1)
      if (from[3] !== to[3]) {
        const parts = from[3] && to[3] ? 6 : 1
        if (!from[3]) all.push([start, [...to.slice(0, 3), 0]])
        for (let k = 1; k < parts; k++) {
          const share = k / parts
          const alpha = from[3] + (to[3] - from[3]) * share
          const part = (c) => (from[c] * from[3] * (1 - share) + to[c] * to[3] * share) / alpha
          all.push([start + (at - start) * share, [part(0), part(1), part(2), alpha]])
        }
        if (!to[3]) return all.push([at, [...from.slice(0, 3), 0]])
      }
    }
    all.push([at, to])
  })
  let last = 0
  return all.map(([at, value]) => [(last = Math.min(Math.max(at, last, 0), 1)), css(value)])
}
