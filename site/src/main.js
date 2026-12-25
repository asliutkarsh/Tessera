import '@fontsource-variable/unbounded/wght.css'
import '@fontsource-variable/onest/wght.css'
import './fonts.css'
import './style.css'
import { gsap } from 'gsap'
import { ScrollTrigger } from 'gsap/ScrollTrigger'
import { SplitText } from 'gsap/SplitText'
import { animate, inView } from 'motion'
import { day } from './day.js'
import { drawing } from './drawing.js'
import { gallery } from './gallery.js'
import { hero } from './hero.js'
import { kinds } from './kinds.js'
import { knows } from './knows.js'
import { world } from './world.js'

gsap.registerPlugin(ScrollTrigger, SplitText)
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches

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
pause.addEventListener('click', () => {
  world.set({ paused: !world.paused })
  showPause()
})
showPause()

hero(document.querySelector('.stage'))
day(document.querySelector('.day'))
kinds(document.querySelector('.kinds'))
knows(document.querySelector('.knows-list'))
drawing(document.querySelector('.drawing'))
gallery(document.querySelector('.gallery'))

ScrollTrigger.create({ start: 24, end: 1e7, toggleClass: { targets: '.top', className: 'stuck' } })

if (!calm) {
  document.fonts.ready.then(() => {
    const title = SplitText.create('h1', { type: 'lines', mask: 'lines', autoSplit: true, onSplit: (split) => gsap.from(split.lines, { yPercent: 105, duration: 0.9, ease: 'power4.out', stagger: 0.09 }) })
    gsap.from('.hero-words > :not(h1)', { y: 18, opacity: 0, duration: 0.7, ease: 'power3.out', stagger: 0.08, delay: 0.35 })
    return title
  })
  for (const section of document.querySelectorAll('.kinds, .knows, .drawing, .gallery, .ai, .install')) {
    // Each part by itself, because a section can be much taller than the screen.
    const parts = section.querySelectorAll('h2, .lead, .kinds-list > figure, .knows-list > figure, .code, dl > div, li, .versions, .filters')
    animate(parts, { opacity: 0, y: 24 }, { duration: 0 })
    let wait = 0
    inView(parts, (part) => {
      // Those that come together follow each other.
      animate(part, { opacity: 1, y: 0 }, { type: 'spring', stiffness: 170, damping: 24, delay: 0.045 * wait++ })
      requestAnimationFrame(() => (wait = 0))
    }, { margin: '0px 0px -6% 0px' })
  }
}
