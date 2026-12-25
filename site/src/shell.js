// What all pages have in common: the colours of the time of day, the header, and the button that stops everything from moving.
import '@fontsource-variable/unbounded/wght.css'
import '@fontsource-variable/onest/wght.css'
import './fonts.css'
import './style.css'
import { world } from './world.js'

/** The page has the colours of the time of day. */
function sky() {
  const hour = world.dayMinutes / 60
  const name = hour < 5.5 || hour >= 20.5 ? 'night' : hour < 8 ? 'dawn' : hour < 17.5 ? 'day' : 'dusk'
  if (document.documentElement.dataset.sky === name) return
  document.documentElement.dataset.sky = name
  document.querySelector('meta[name=theme-color]').content = { night: '#0c0d20', dawn: '#ffc4b3', day: '#a9d3f7', dusk: '#2c1a45' }[name]
}
sky()
world.onChange(sky)
setInterval(sky, 60_000)

const pause = document.querySelector('.pause')
const showPause = () => {
  pause.textContent = world.paused ? 'Play' : 'Pause'
  pause.setAttribute('aria-pressed', world.paused)
  pause.setAttribute('aria-label', world.paused ? 'Let the widgets move' : 'Stop the widgets from moving')
}
pause.addEventListener('click', () => world.set({ paused: !world.paused }))
world.onChange((changed) => changed.includes('paused') && showPause())
showPause()

const top = document.querySelector('.top')
const stick = () => top.classList.toggle('stuck', scrollY > 24)
addEventListener('scroll', stick, { passive: true })
stick()

// The torch of the made-up phone lights the page, around the pointer.
const light = (x, y) => {
  document.body.style.setProperty('--x', `${x}px`)
  document.body.style.setProperty('--y', `${y}px`)
}
addEventListener('pointermove', ({ clientX, clientY }) => world.phone.torch && light(clientX, clientY), { passive: true })
addEventListener('pointerdown', ({ clientX, clientY }) => light(clientX, clientY), { passive: true })
world.onChange((changed) => changed.includes('phone') && document.documentElement.classList.toggle('lit', !!world.phone.torch))
