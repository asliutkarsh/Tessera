import { gsap } from 'gsap'
import { animate } from 'motion'
import { load } from './designs.js'
import { MOSAIC } from './picks.js'
import { Tile } from './tile.js'
import { world } from './world.js'

const SKIES = { clear: 'Clear', cloudy: 'Cloudy', fog: 'Fog', rain: 'Rain', snow: 'Snow', storm: 'Storm' }
const kind = ([width, height]) => (width > height * 1.4 ? 'wide' : width > 300 ? 'large' : 'small')

export function day(section) {
  const mosaic = section.querySelector('.mosaic')
  const tiles = MOSAIC.map((id, i) => {
    const tile = new Tile({ read: () => load(id), label: id, sharp: i ? 1 : 1.6 })
    mosaic.append(tile.element)
    return tile
  })
  tiles[0].element.classList.add('center')
  Promise.all(MOSAIC.map(load)).then((designs) => {
    designs.forEach((design, i) => {
      tiles[i].element.classList.add(kind(design.size))
      tiles[i].canvas.setAttribute('aria-label', design.name)
    })
  })
  controls(section)

  gsap.matchMedia().add({ wide: '(min-width: 60.01rem) and (prefers-reduced-motion: no-preference)', narrow: '(max-width: 60rem) and (prefers-reduced-motion: no-preference)' }, ({ conditions }) => {
    // Begins with a single tile, and ends with the whole mosaic.
    const others = tiles.slice(1).map((tile) => tile.element)
    // In percent, because it only has its full size once the widgets are there.
    const middle = { x: 0, y: 0, xPercent: -50, yPercent: -50 }
    if (conditions.wide) {
      gsap.timeline({ scrollTrigger: { trigger: section.querySelector('.day-pin'), start: 'top top', end: '+=110%', scrub: 0.6, pin: true, anticipatePin: 1 } })
        .fromTo(mosaic, { ...middle, scale: 1.75, xPercent: -71 }, { ...middle, scale: 1, duration: 1, ease: 'power2.inOut' }, 0)
        .from(others, { opacity: 0, scale: 0.55, duration: 0.45, ease: 'back.out(1.5)', stagger: { each: 0.03, from: 'center', grid: 'auto' } }, 0.12)
        .from(section.querySelectorAll('.day-panel > *'), { opacity: 0, x: -34, duration: 0.3, ease: 'power2.out', stagger: 0.06 }, 0.7)
    } else {
      gsap.timeline({ scrollTrigger: { trigger: section, start: 'top 85%', end: 'top 5%', scrub: 0.5 } })
        .fromTo(mosaic, { ...middle, scale: 1.5 }, { ...middle, scale: 1, duration: 1, ease: 'power1.out' }, 0)
        .from(others, { opacity: 0, scale: 0.6, duration: 0.5, stagger: { each: 0.03, from: 'center' } }, 0)
    }
  })
}

function controls(section) {
  const time = section.querySelector('#time')
  const battery = section.querySelector('#battery')
  const reset = section.querySelector('#reset')
  const show = () => {
    const minutes = world.dayMinutes
    if (document.activeElement !== time || world.minutes === null) time.value = minutes
    const text = new Date(2000, 0, 1, 0, minutes).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
    section.querySelector('#time-now').textContent = text
    time.setAttribute('aria-valuetext', text)
    battery.value = world.battery
    section.querySelector('#battery-now').textContent = `${world.battery}%`
    reset.hidden = world.minutes === null
  }
  time.addEventListener('input', () => world.set({ minutes: Number(time.value) }))
  battery.addEventListener('input', () => world.set({ battery: Number(battery.value) }))
  reset.addEventListener('click', () => {
    const now = new Date()
    animate(world.minutes, now.getHours() * 60 + now.getMinutes(), {
      type: 'spring', stiffness: 60, damping: 16,
      onUpdate: (value) => world.set({ minutes: Math.min(Math.max(Math.round(value), 0), 1439) }),
      onComplete: () => world.set({ minutes: null }),
    })
    time.focus()
  })
  const choices = section.querySelector('#sky')
  for (const [value, name] of Object.entries(SKIES)) {
    const label = document.createElement('label')
    label.className = 'chip'
    const input = Object.assign(document.createElement('input'), { type: 'radio', name: 'sky', value, checked: value === world.sky })
    input.addEventListener('change', () => world.set({ sky: value }))
    label.append(input, name)
    choices.append(label)
  }
  show()
  world.onChange(show)
  setInterval(() => world.minutes === null && show(), 15_000)
}
