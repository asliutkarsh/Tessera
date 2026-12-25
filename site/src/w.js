import './shell.js'
import { PAGE } from './about.js'
import { make, offer, watchPace } from './offer.js'
import { nameOf, readLink } from './share.js'

const PROBLEMS = {
  empty: ['There is no widget in this link', 'The link to a widget goes on after the # sign, and this one stops there. Ask for it again, or look around in the community.'],
  damaged: ['This link is damaged', 'Some apps cut off long links. Ask for it to be sent again, or for the widget as a file.'],
  large: ['This is too large for a widget', 'There is more in this link than any widget needs, so it is not opened here.'],
  browser: ['This browser is too old for this page', 'Update it, or open the link on a phone that has Tessera.'],
}
const main = document.querySelector('main')

function sorry(kind) {
  const [title, words] = PROBLEMS[kind]
  document.title = `${title}. Tessera`
  main.replaceChildren(make('div', { class: 'notice' },
    make('h1', { tabindex: '-1' }, title),
    make('p', { class: 'lead' }, words),
    make('p', { class: 'actions' }, make('a', { class: 'button', href: '/community/' }, 'See the community'), make('a', { class: 'button quiet', href: '/' }, 'What is Tessera?')),
  ))
}

async function show() {
  const packed = location.hash.slice(1)
  try {
    const drawing = await readLink(packed)
    const shown = await offer(drawing, { packed, link: `${PAGE}/w/#${packed}`, more: make('p', { class: 'lead' }, 'Somebody made this widget with Tessera and shares it with you.') })
    // Another link can have been opened since then.
    if (packed !== location.hash.slice(1)) return
    document.title = `${nameOf(drawing)}. A widget for Tessera`
    main.replaceChildren(shown)
  } catch (problem) {
    sorry(problem.kind ?? 'damaged')
  }
}

addEventListener('hashchange', async () => {
  await show()
  main.querySelector('h1').focus()
})
show()
watchPace()
