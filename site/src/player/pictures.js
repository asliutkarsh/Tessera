// Signs, photos and the icons of apps. They are only fetched for a drawing that needs them.
import { css } from './colors.js'
import { parsePath } from './path.js'

/** They are drawn on a square of so many units. */
export const GRID = 24
let icons = null
const outlines = new Map()

/** The outline of a sign, around its middle. */
export function icon(name) {
  if (!icons?.[name]) return null
  if (!outlines.has(name)) outlines.set(name, parsePath(icons[name]).map(([command, ...numbers]) => [command, ...numbers.map((it) => it - GRID / 2)]))
  return outlines.get(name)
}

const fetched = new Map()
const once = (address, read) => {
  if (!fetched.has(address)) fetched.set(address, fetch(address).then((response) => (response.ok ? read(response) : Promise.reject(new Error(address)))))
  return fetched.get(address)
}
const photos = new Map()

/** Resolves when everything is there that a drawing has pictures of. */
export async function pictures(design) {
  const text = JSON.stringify(design)
  const wanted = []
  if (/"(icon|apps)"/.test(text)) wanted.push(once('/icons.json', (it) => it.json()).then((it) => (icons = it)))
  if (text.includes('"photos"')) {
    for (let i = 1; i <= 6; i++) wanted.push(once(`/samples/photo${i}.webp`, (it) => it.blob()).then(createImageBitmap).then((it) => photos.set(`photo${i}`, it)))
  }
  if (text.includes('"music"')) wanted.push(once('/samples/cover1.webp', (it) => it.blob()).then(createImageBitmap).then((it) => photos.set('cover1', it)))
  await Promise.all(wanted)
}

const SAMPLES = {
  phone: ['phone', '#2E9E6B'], messages: ['message', '#3D7BF0'], camera: ['camera', '#5B5F73'], music: ['music', '#E2566E'], maps: ['location', '#1D9A8A'], mail: ['mail', '#E0772F'],
  calendar: ['calendar', '#4B63D6'], browser: ['globe', '#2A8FC4'], photos: ['photo', '#B65BD0'], notes: ['note', '#D9A21B'], clock: ['clock', '#3A3F58'], shop: ['store', '#C2475B'],
}

/** A function that draws the picture at an address into a shape, or null if there is none. `tint` is a colour as numbers. */
export function picture(address, width, height, tint, solid) {
  const [kind, ...rest] = address.split(':')
  if (kind === 'sample') {
    const image = photos.get(rest[0])
    if (!image) return null
    const scale = Math.max(width / image.width, height / image.height)
    const [w, h] = [width / scale, height / scale]
    const part = [(image.width - w) / 2, (image.height - h) / 2, w, h]
    if (!tint) return (c) => c.drawImage(image, ...part, 0, 0, width, height)
    const single = new OffscreenCanvas(Math.ceil(w), Math.ceil(h))
    const s = single.getContext('2d')
    s.filter = 'grayscale(1)'
    s.drawImage(image, ...part, 0, 0, w, h)
    s.filter = 'none'
    s.globalCompositeOperation = 'multiply'
    s.fillStyle = css([...tint.slice(0, 3), 1])
    s.fillRect(0, 0, w, h)
    return (c) => c.drawImage(single, 0, 0, w, h, 0, 0, width, height)
  }
  const [sign, color] = SAMPLES[rest[1]] ?? SAMPLES.phone
  const outline = icon(sign)
  if (!outline) return null
  const path = solid(outline)
  const size = Math.min(width, height)
  const plain = kind === 'glyph' && tint
  return (c) => {
    c.translate(width / 2, height / 2)
    if (!plain) {
      c.fillStyle = color
      c.beginPath()
      c.arc(0, 0, size / 2, 0, 2 * Math.PI)
      c.fill()
    }
    c.fillStyle = plain ? css(tint) : '#fff'
    c.scale((size * (plain ? 0.72 : 0.56)) / GRID, (size * (plain ? 0.72 : 0.56)) / GRID)
    c.fill(path)
  }
}
