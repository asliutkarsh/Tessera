import './shell.js'
import { load } from './designs.js'
import { Tile } from './tile.js'

const tile = new Tile({ read: () => load('fading-ghost'), label: 'A ghost that fades as the battery runs down' })
document.querySelector('.offer-stage').append(tile.element)
