import './shell.js'
import { gsap } from 'gsap'
import { ScrollTrigger } from 'gsap/ScrollTrigger'
import { SplitText } from 'gsap/SplitText'
import { animate, inView } from 'motion'
import { day } from './day.js'
import { drawing } from './drawing.js'
import { gallery } from './gallery.js'
import { handover } from './handover.js'
import { hero } from './hero.js'
import { kinds } from './kinds.js'
import { knows } from './knows.js'

gsap.registerPlugin(ScrollTrigger, SplitText)
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches

hero(document.querySelector('.stage'))
day(document.querySelector('.day'))
kinds(document.querySelector('.kinds'))
knows(document.querySelector('.knows-list'))
drawing(document.querySelector('.drawing'))
gallery(document.querySelector('.gallery'))
handover(document.querySelector('.handover'))

if (!calm) {
  document.fonts.ready.then(() => {
    const title = SplitText.create('h1', { type: 'lines', mask: 'lines', autoSplit: true, onSplit: (split) => gsap.from(split.lines, { yPercent: 105, duration: 0.9, ease: 'power4.out', stagger: 0.09 }) })
    gsap.from('.hero-words > :not(h1)', { y: 18, opacity: 0, duration: 0.7, ease: 'power3.out', stagger: 0.08, delay: 0.35 })
    return title
  })
  for (const section of document.querySelectorAll('.kinds, .knows, .drawing, .gallery, .share, .fresh, .ai, .install')) {
    // Each part by itself, because a section can be much taller than the screen.
    const parts = section.querySelectorAll('h2, .lead, .kinds-list > figure, .knows-list > figure, .code, dl > div, li, .versions, .filters, .handover > *')
    animate(parts, { opacity: 0, y: 24 }, { duration: 0 })
    let wait = 0
    inView(parts, (part) => {
      // Those that come together follow each other.
      animate(part, { opacity: 1, y: 0 }, { type: 'spring', stiffness: 170, damping: 24, delay: 0.045 * wait++ })
      requestAnimationFrame(() => (wait = 0))
    }, { margin: '0px 0px -6% 0px' })
  }
}
