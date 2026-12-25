import { load } from './designs.js'
import { KNOWS } from './picks.js'
import { lively, Tile } from './tile.js'

export function knows(list) {
  KNOWS.forEach(({ id, name, words }) => {
    const figure = document.createElement('figure')
    const tile = new Tile({ read: () => load(id), label: name })
    const caption = document.createElement('figcaption')
    const title = document.createElement('strong')
    title.textContent = name
    caption.append(title, words)
    figure.append(tile.element, caption)
    list.append(figure)
    load(id).then(({ size: [width, height] }) => figure.classList.add(width > height * 1.4 ? 'wide' : 'small-tile'))
    lively(tile.element)
  })
}
