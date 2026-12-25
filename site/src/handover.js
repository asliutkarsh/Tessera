import { PAGE } from './about.js'
import { load } from './designs.js'
import { make } from './offer.js'
import { writeLink } from './share.js'
import { lively, Tile } from './tile.js'

/** A message with a widget in it. The link is a real one. */
export function handover(place) {
  const tile = new Tile({ read: () => load('snow-globe'), label: 'A snow globe with the time in it' })
  const link = make('a', { href: '/w/' }, `${new URL(PAGE).host}/w/#`)
  place.append(make('p', { class: 'message' }, 'Look, it snows on my home screen now ', link), tile.element)
  lively(tile.element)
  load('snow-globe').then(writeLink).then((packed) => {
    link.href = `/w/#${packed}`
    link.append(`${packed.slice(0, 14)}…`)
  }).catch(() => link.remove())
}
