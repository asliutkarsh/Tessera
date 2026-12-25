// The widgets that come with the app, each with everything it needs.
import { pictures } from './player/pictures.js'
import { first } from 'virtual:gallery'

const designs = new Map()
/** A design with its pictures, and for a stack with the designs in it. */
export function load(id) {
  if (!designs.has(id)) designs.set(id, read(id))
  return designs.get(id)
}

async function read(id) {
  const design = first[id] ?? (await fetched(id))
  if (design.stack) {
    const cards = await Promise.all(design.stack.map(load))
    return { size: cards[0].size, ...design, stack: cards }
  }
  await pictures(design)
  return design
}

async function fetched(id) {
  const response = await fetch(`/widgets/${id}.json`)
  if (!response.ok) throw new Error(`No widget ${id}`)
  return response.json()
}
