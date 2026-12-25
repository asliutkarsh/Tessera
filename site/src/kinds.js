import { animate } from 'motion'
import { KINDS } from './picks.js'
import { lively, load, Tile } from './tile.js'
import { world } from './world.js'

export function kinds(section) {
  const list = section.querySelector('.kinds-list')
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches
  for (const { id, name, words } of KINDS) {
    const figure = document.createElement('figure')
    const tile = new Tile({ id, label: name })
    const caption = document.createElement('figcaption')
    const title = document.createElement('strong')
    title.textContent = name
    caption.append(title, words)
    figure.append(tile.element, caption)
    list.append(figure)
    lively(tile.element)
    load(id).then((design) => {
      const { size: [width, height], stack } = design
      // Right away, so that the keyboard finds what can be tapped.
      tile.show(design)
      figure.classList.add(width > height * 1.4 ? 'wide' : width > 300 ? 'large' : 'small')
      if (stack && !calm) turn(tile)
    })
  }

  // The torch of the made-up phone lights the page, around the pointer.
  const light = (x, y) => {
    document.body.style.setProperty('--x', `${x}px`)
    document.body.style.setProperty('--y', `${y}px`)
  }
  addEventListener('pointermove', ({ clientX, clientY }) => world.phone.torch && light(clientX, clientY), { passive: true })
  addEventListener('pointerdown', ({ clientX, clientY }) => light(clientX, clientY), { passive: true })
  world.onChange((changed) => changed.includes('phone') && document.documentElement.classList.toggle('lit', !!world.phone.torch))
}

/** Shows what a stack is by turning to the next card now and then, until somebody does it themselves. */
function turn(tile) {
  let isSeen = false
  new IntersectionObserver(([{ isIntersecting }]) => (isSeen = isIntersecting), { threshold: 0.9 }).observe(tile.element)
  const timer = setInterval(() => {
    if (!isSeen || world.paused || document.hidden) return
    tile.next()
    animate(tile.element, { scale: [0.985, 1] }, { type: 'spring', stiffness: 420, damping: 16 })
  }, 3200)
  for (const event of ['pointerdown', 'focusin']) tile.element.addEventListener(event, () => clearInterval(timer), { once: true })
}
