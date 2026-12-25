import './shell.js'
import { PAGE } from './about.js'
import { load } from './designs.js'
import { make, offer, watchPace } from './offer.js'
import { pictures } from './player/pictures.js'
import { readDrawing, writeLink } from './share.js'
import { lively, Tile } from './tile.js'

const FROM = 'https://raw.githubusercontent.com/asliutkarsh/Tessera/community'
const ID = /^[a-z0-9-]{1,60}$/
const PER_PAGE = 24
/** Some that come with the app, for as long as there are no others. */
const EXAMPLES = ['cat', 'cookie-clock', 'mumbai', 'plant']

const shelf = document.querySelector('.shelf')
const search = document.querySelector('#search')
const filters = document.querySelector('.filters')
const count = document.querySelector('.count')
const more = document.querySelector('.more')
const dialog = document.querySelector('dialog')

let widgets = null
let limit = PER_PAGE

const drawings = new Map()
/** Each is only fetched once somebody comes near it. */
function drawing(id) {
  if (!drawings.has(id)) {
    drawings.set(id, fetch(`${FROM}/widgets/${id}.json`).then(async (response) => {
      if (!response.ok) throw new Error(id)
      return readDrawing(await response.text())
    }).catch((problem) => {
      drawings.delete(id)
      throw problem
    }))
  }
  return drawings.get(id)
}

const isLength = (it) => Number.isFinite(it) && it >= 40 && it <= 2000
const isWhole = (it) => it && ID.test(it.id) && typeof it.name === 'string' && it.name.trim() && isLength(it.width) && isLength(it.height)

/** All of them, the newest first, without those that have something wrong with them. */
async function read() {
  const response = await fetch(`${FROM}/index.json`)
  // The branch is only there once the first one is published.
  if (response.status === 404) return []
  if (!response.ok) throw new Error(`${response.status}`)
  const { widgets: all } = await response.json()
  return (Array.isArray(all) ? all : []).filter(isWhole).map(({ id, name, by, width, height, words }) => ({
    id, width, height, name: name.trim().slice(0, 60), by: typeof by === 'string' && /^[\w-]{1,60}$/.test(by) ? by : null,
    words: Array.isArray(words) ? words.filter((it) => typeof it === 'string') : [],
  }))
}

const shape = ({ width, height }) => (width < height * 1.4 ? (width < 300 ? 'small' : 'large') : 'wide')

function figure(widget) {
  const { id, name, by, width, height } = widget
  const tile = new Tile({
    read: () => drawing(id).then(async (it) => {
      await pictures(it)
      return it
    }),
    label: name, tappable: false, isGuest: true,
  })
  tile.element.style.aspectRatio = `${width} / ${height}`
  tile.element.style.setProperty('--round', `${(24 / width) * 100}% / ${(24 / height) * 100}%`)
  tile.element.addEventListener('broken', () => tile.element.append(make('span', { class: 'missing' }, 'This one could not be loaded')))
  lively(tile.element)
  // The link says what it is.
  tile.element.setAttribute('aria-hidden', 'true')
  return make('figure', { class: shape(widget) }, tile.element, make('figcaption', {}, make('a', { href: `#${id}` }, name), by && make('span', {}, `by ${by}`)))
}

const ghost = (kind, ...children) => make('div', { class: `ghost ${kind}` }, ...children)

const figures = new Map()
function show() {
  const words = search.value.trim().toLowerCase().split(/\s+/)
  const found = widgets.filter(({ name, by, words: others }) => {
    const all = [name, by, ...others].join(' ').toLowerCase()
    return words.every((it) => all.includes(it))
  })
  shelf.replaceChildren(...found.slice(0, limit).map((it) => {
    if (!figures.has(it.id)) figures.set(it.id, figure(it))
    return figures.get(it.id)
  }))
  more.hidden = found.length <= limit
  count.textContent = found.length === widgets.length ? '' : found.length === 0 ? 'Nobody has published one like this yet. It could be yours.' : `${found.length} ${found.length === 1 ? 'widget' : 'widgets'}`
}

/** Nobody has published anything. */
function invite() {
  count.textContent = ''
  const examples = EXAMPLES.map((id) => {
    const tile = new Tile({ read: () => load(id), label: 'An example that comes with the app' })
    const holder = make('figure', {}, tile.element)
    load(id).then(({ size: [width, height] }) => (holder.className = shape({ width, height })))
    return holder
  })
  shelf.replaceChildren(
    ghost('large invitation', make('h2', {}, 'The first place is yours'), make('p', {}, 'Nobody has published a widget yet. Yours would be the first that everybody sees here.'), make('a', { class: 'button', href: '#publish' }, 'Publish yours')),
    ...examples,
  )
  count.textContent = 'The ones that move come with the app.'
}

async function start() {
  count.textContent = 'Fetching the widgets…'
  shelf.replaceChildren(...['wide', 'small', 'small', 'wide', 'large', 'small'].map((kind) => ghost(kind)))
  try {
    widgets = await read()
  } catch {
    const again = make('button', { type: 'button', class: 'button' }, 'Try again')
    again.addEventListener('click', start)
    count.textContent = ''
    shelf.replaceChildren(make('div', { class: 'notice', role: 'alert' }, make('h2', {}, 'The widgets could not be fetched'), make('p', {}, 'They come from GitHub. Check your connection.'), again))
    return
  }
  filters.hidden = widgets.length === 0
  if (widgets.length) show()
  else invite()
  open()
}

// One widget by itself, at an address of its own

let isOpenedHere = false
shelf.addEventListener('click', (event) => (isOpenedHere ||= !!event.target.closest('figcaption a')))

/** Other addresses are places on the page. */
const isWidget = (hash) => ID.test(hash) && !document.getElementById(hash)

/** What was there stops moving. */
function put(...children) {
  const inside = dialog.querySelector('.inside')
  inside.querySelector('.tile')?.tile.remove()
  inside.replaceChildren(...children)
}
const say = (title, words) => put(make('div', { class: 'notice' }, make('h2', { id: 'offer-name' }, title), make('p', {}, words)))

async function open() {
  const id = location.hash.slice(1)
  if (!isWidget(id)) return dialog.close()
  const widget = widgets?.find((it) => it.id === id)
  if (!widget) say('This widget is not here any more', 'Whoever made it may have taken it back.')
  else say(widget.name, 'One moment…')
  if (!dialog.open) dialog.showModal()
  if (!widget) return
  try {
    const design = await drawing(id)
    const packed = await writeLink(design).catch(() => null)
    const report = `https://github.com/asliutkarsh/Tessera/issues/new?template=report.yml&title=${encodeURIComponent(`Report: ${widget.name}`)}&widget=${id}`
    const shown = await offer(design, {
      packed, link: `${PAGE}/community/#${id}`, heading: 'h2',
      more: widget.by && make('p', { class: 'lead' }, 'by ', make('a', { href: `https://github.com/${widget.by}`, rel: 'nofollow noopener' }, widget.by)),
      actions: [make('a', { class: 'text-button', href: report }, 'Report')],
    })
    if (id === location.hash.slice(1)) put(shown)
  } catch {
    if (id === location.hash.slice(1)) say('This widget could not be loaded', 'Check your connection and open it again.')
  }
}

dialog.addEventListener('close', () => {
  put()
  const wasOpenedHere = isOpenedHere
  isOpenedHere = false
  if (!isWidget(location.hash.slice(1))) return
  if (wasOpenedHere) history.back()
  else history.replaceState(null, '', location.pathname)
})
dialog.addEventListener('click', (event) => event.target === dialog && dialog.close())
dialog.querySelector('.close').addEventListener('click', () => dialog.close())
addEventListener('hashchange', open)
search.addEventListener('input', () => {
  limit = PER_PAGE
  show()
})
more.addEventListener('click', () => {
  const first = limit
  limit += PER_PAGE
  show()
  shelf.children[first]?.querySelector('a')?.focus({ preventScroll: true })
})
start()
watchPace()
