// A widget that somebody made: large, with what it uses in plain words, and how to get it onto a phone.
import { PAGE } from './about.js'
import { pictures } from './player/pictures.js'
import { nameOf, uses } from './share.js'
import { Tile } from './tile.js'
import { world } from './world.js'

/** So many pictures of the page in a row that each took so many milliseconds, and the widgets had better stand still. */
const SLOW_FRAMES = 6
const SLOW_FRAME = 150

/** An element. What is given as a text stays text, whatever is in it. */
export function make(tag, attributes = {}, ...children) {
  const element = document.createElement(tag)
  for (const [name, value] of Object.entries(attributes)) if (value !== null) element.setAttribute(name, value)
  element.append(...children.filter((it) => it !== null))
  return element
}

const isAndroid = /android/i.test(navigator.userAgent)
/** Opens the app with the widget in it, and the way to install the app where there is none. */
const opening = (packed) =>
  `intent://w?d=${packed}#Intent;scheme=tessera;package=dev.tessera.app;S.browser_fallback_url=${encodeURIComponent(`${PAGE}/#install`)};end`

/** `packed` is the drawing as it stands in a link, or null where the browser cannot make that. `more` comes below the name, and `actions` after the others. */
export async function offer(drawing, { packed, link, heading = 'h1', more = null, actions = [] }) {
  await pictures(drawing)
  const name = nameOf(drawing)
  const [width, height] = drawing.size
  const tile = new Tile({ design: drawing, label: name, isGuest: true })
  tile.element.style.setProperty('--ratio', width / height)
  const stage = make('div', { class: 'offer-stage' }, tile.element)
  tile.element.addEventListener('broken', () => stage.replaceChildren(make('p', { class: 'offer-broken' }, 'This page cannot draw this widget. The app may still be able to.')))
  tile.show(drawing)

  const said = make('span', { role: 'status' })
  const copy = make('button', { type: 'button', class: 'button quiet' }, 'Copy the link')
  copy.addEventListener('click', async () => {
    const isCopied = await navigator.clipboard.writeText(link).then(() => true, () => false)
    said.textContent = isCopied ? 'Copied.' : 'This did not work. Copy it from the address bar.'
  })
  const get = (kind) => make('a', { class: `button${kind}`, href: '/#install' }, 'Get the app')
  const buttons = isAndroid && packed ? [make('a', { class: 'button', href: opening(packed) }, 'Add to my phone'), get(' quiet')] : [copy, get(' quiet')]
  const hint = isAndroid && packed ? 'It opens in Tessera, where you can still change it. No Tessera yet? Get the app, then come back to this page.'
    : 'To add this widget, open the link on your Android phone.'

  return make('div', { class: 'offer' },
    stage,
    make('div', { class: 'offer-words' },
      make(heading, { id: 'offer-name', tabindex: '-1' }, name),
      more,
      make('p', { class: 'actions' }, ...buttons, ...actions),
      make('p', { class: 'small' }, hint, ' ', said),
      make('ul', { class: 'uses', 'aria-label': 'What it does' }, ...uses(drawing).map((it) => make('li', {}, it))),
      make('p', { class: 'small' }, 'What it shows here is made up. On your phone it shows what is yours.'),
    ),
  )
}

/** A drawing can also be hard work for the part of the browser that puts the page together. Then everything stands still, until somebody presses Play. */
export function watchPace() {
  let before = 0
  let slow = 0
  requestAnimationFrame(function frame(time) {
    slow = time - before > SLOW_FRAME && before && !world.paused && !document.hidden ? slow + 1 : 0
    if (slow > SLOW_FRAMES) world.set({ paused: true })
    before = time
    requestAnimationFrame(frame)
  })
}
