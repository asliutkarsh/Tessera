// A drawing in an address, and what somebody should know about one before they take it.
//
// Whatever is read here can come from anybody. The workflow for the community (.github/community) uses the same code.

export const PAGE = 'https://tessera-5hf.pages.dev'
/** The limits of the app: Motion.MAX_LENGTH and JsonDepth.kt. */
const MAX_LENGTH = 200_000
const MAX_LEVELS = 100
const MAX_CARDS = 8
/** Several times what the largest drawings have. */
const MAX_NAMES = 300
const MAX_SOURCES = 60

/** `kind` is `empty`, `damaged`, `large` or `browser`, for one that cannot unpack anything. */
export class LinkError extends Error {
  constructor(kind) {
    super(kind)
    this.kind = kind
  }
}
const wrong = (kind) => {
  throw new LinkError(kind)
}

/** The drawing in the part of a link after `#`. */
export async function readLink(packed) {
  if (!packed) wrong('empty')
  if (!/^[\w-]+$/.test(packed)) wrong('damaged')
  if (packed.length > MAX_LENGTH) wrong('large')
  if (packed.length % 4 === 1) wrong('damaged')
  return readDrawing(await unpack(Uint8Array.from(atob(packed.replaceAll('-', '+').replaceAll('_', '/')), (it) => it.charCodeAt(0))))
}

export async function writeLink(drawing) {
  const stream = new Blob([JSON.stringify(drawing)]).stream().pipeThrough(packer(globalThis.CompressionStream))
  const bytes = new Uint8Array(await new Response(stream).arrayBuffer())
  let text = ''
  for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192))
  return btoa(text).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')
}

function packer(Stream) {
  try {
    return new Stream('deflate-raw')
  } catch {
    return wrong('browser')
  }
}

/** Stops as soon as it is too much, because a few bytes can become a great many. */
async function unpack(bytes) {
  const reader = new Blob([bytes]).stream().pipeThrough(packer(globalThis.DecompressionStream)).getReader()
  const decoder = new TextDecoder('utf-8', { fatal: true })
  let text = ''
  for (;;) {
    const { done, value } = await reader.read().catch(() => wrong('damaged'))
    try {
      text += decoder.decode(value, { stream: !done })
    } catch {
      wrong('damaged')
    }
    if (text.length > MAX_LENGTH) {
      reader.cancel().catch(() => {})
      wrong('large')
    }
    if (done) return text
  }
}

/** Every level takes some stack, and a hostile text has thousands of them. */
function isNestedTooDeep(text) {
  let levels = 0
  let isQuoted = false
  for (let i = 0; i < text.length; i++) {
    const char = text[i]
    if (char === '\\') i++
    else if (char === '"') isQuoted = !isQuoted
    else if (isQuoted) continue
    else if (char === '[' || char === '{') {
      if (++levels > MAX_LEVELS) return true
    } else if (char === ']' || char === '}') levels--
  }
  return false
}

const isObject = (it) => typeof it === 'object' && it !== null && !Array.isArray(it)

/** Only what has the shape of a drawing gets through. Mistakes inside it are left to the painter. */
export function readDrawing(text) {
  if (text.length > MAX_LENGTH) wrong('large')
  if (isNestedTooDeep(text)) wrong('damaged')
  let root
  try {
    root = JSON.parse(text)
  } catch {
    wrong('damaged')
  }
  if (!isObject(root)) wrong('damaged')
  const isLarge = ({ let: names = {}, data = {} }) => Object.keys(names).length > MAX_NAMES || Object.keys(data).length > MAX_SOURCES
  if (root.stack === undefined) {
    if (!isDrawing(root)) wrong('damaged')
    if (isLarge(root)) wrong('large')
    return root
  }
  const { stack } = root
  if (!Array.isArray(stack) || !stack.length || stack.length > MAX_CARDS || !stack.every((it) => isObject(it) && it.stack === undefined && isDrawing(it))) wrong('damaged')
  if (root.size !== undefined && !isSize(root.size)) wrong('damaged')
  if (stack.some(isLarge)) wrong('large')
  return { ...root, size: root.size ?? stack[0].size }
}

const isSize = (size) => Array.isArray(size) && size.length === 2 && size.every((it) => typeof it === 'number' && it >= 40 && it <= 2000)
const isDrawing = ({ size, draw, data = {}, let: names = {} }) =>
  isSize(size) && Array.isArray(draw) && isObject(names) && isObject(data) && Object.values(data).every((it) => isObject(it) && Object.hasOwn(SHOWS, it.type))

/** As the app shortens it. */
export const nameOf = ({ name, stack }) => (typeof name === 'string' && name.trim().slice(0, 60).trim()) || (stack ? 'Stack' : 'Widget')

/** The end of it says whose it is, so that stays when it is long. */
const host = (url) => {
  try {
    return new URL(url).host.replace(/^.+(?=.{60}$)/, '…') || null
  } catch {
    return null
  }
}

/** What a source is for, in words that need no explanation. */
const SHOWS = {
  weather: ({ place }) => `Shows the weather in ${String(place).trim().slice(0, 60)}`,
  rest: ({ url }) => `Reads numbers from ${host(url) ?? 'an address that does not work'}`,
  feed: ({ url }) => `Reads news from ${host(url) ?? 'an address that does not work'}`,
  counter: () => 'Counts what you tap',
  steps: () => 'Shows your steps',
  calendar: () => 'Shows what is next in your calendar',
  device: () => 'Shows how your phone is doing, such as its battery',
  music: () => 'Shows what is playing',
  sleep: () => 'Shows how you slept',
  heart: () => 'Shows your pulse',
  workouts: () => 'Shows your sport',
  text: () => 'Shows words that you write',
  list: () => 'Keeps a list of yours',
  date: () => 'Counts to or from a day that you pick',
  photos: () => 'Shows photos that you pick',
  apps: () => 'Opens apps that you pick',
  contacts: () => 'Calls or writes to people that you pick',
  timer: () => 'Has a timer',
}
/** What only the phone or the person knows. A counter that is never reset is how a widget remembers which of its pages it shows. */
const isPrivate = ({ type, resets }) => !['weather', 'rest', 'feed'].includes(type) && !(type === 'counter' && resets === 'never')

const SWITCHES = [[/^torch/, 'Switches your torch'], [/^ringer/, 'Changes whether your phone rings'], [/^volume:/, 'Changes the volume'], [/^media:/, 'Controls your music']]

const cardsOf = (drawing) => drawing.stack ?? [drawing]
const list = (it) => (Array.isArray(it) ? it : [it])
/** Everything that a tap may do, as it is written. */
const orders = (taps) => list(taps ?? []).flatMap((it) => list(it?.do ?? [])).filter((it) => typeof it === 'string')

const HTTPS = 'https://'
/** Names in a formula, without the parts of data after a dot. `cal_age` is about `cal`. */
const namesIn = (text) => [...text.matchAll(/(?<![\w$.])[A-Za-z_$]\w*/g)].map(([it]) => it.replace(/_(shown|age|left|passed)$/, ''))
const isStart = (text) => text !== '' && (HTTPS.startsWith(text.toLowerCase()) || text.toLowerCase().startsWith(HTTPS))

/**
 * The web pages that taps can open: the `order` as it is written, the `hosts` that are known, and `isPrivate` when something that only
 * the phone or the person knows may become part of the address. Rather one too many than one too few.
 */
export function pages(drawing) {
  return cardsOf(drawing).flatMap(({ data = {}, let: names = {}, taps }) => {
    const known = new Map(Object.entries(data).map(([name, it]) => [name, { isPrivate: isPrivate(it), isSent: !!it.url, hosts: new Set([host(it.url)].filter(Boolean)), starts: false }]))
    const about = (text) => {
      const all = { isPrivate: false, isSent: false, hosts: new Set(), starts: false }
      for (const name of new Set(namesIn(text))) {
        const it = known.get(name)
        if (!it) continue
        for (const key of ['isPrivate', 'isSent', 'starts']) all[key] ||= it[key]
        it.hosts.forEach((one) => all.hosts.add(one))
      }
      all.starts ||= [...text.matchAll(/'([^']*)'|"([^"]*)"/g)].some(([, one, other]) => isStart((one ?? other).trim()))
      for (const [url] of text.matchAll(/https:\/\/[^\s'"{}|]*/gi)) if (host(url)) all.hosts.add(host(url))
      return all
    }
    // A name can stand for others that come before it.
    for (const [name, value] of Object.entries(names)) known.set(name, about(typeof value === 'string' ? value : JSON.stringify(value)))
    return orders(taps).flatMap((order) => {
      const [before] = order.split('{')
      const { isPrivate, isSent, hosts, starts } = about(order)
      if (before.trim() ? !isStart(before.trim()) : !starts && !isSent) return []
      return [{ order, hosts: [...hosts], isPrivate: isPrivate && order.includes('{') }]
    })
  })
}

/** What a drawing uses, one sentence for each thing. */
export function uses(drawing) {
  const cards = cardsOf(drawing)
  const found = cards.length > 1 ? [`Holds ${cards.length} widgets, one behind the other`] : []
  found.push(...cards.flatMap((card) => [
    ...Object.values(card.data ?? {}).map((source) => SHOWS[source.type](source)),
    ...SWITCHES.filter(([order]) => orders(card.taps).some((it) => order.test(it))).map(([, words]) => words),
  ]))
  for (const { hosts, isPrivate } of pages(drawing)) {
    for (const it of hosts.length ? hosts : ['a page on the web']) found.push(`Opens ${it} when you tap it${isPrivate ? ', and may tell it something from your phone' : ''}`)
  }
  return [...new Set(found)]
}
