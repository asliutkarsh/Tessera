import { gsap } from 'gsap'
import { animate } from 'motion'
import { load } from './designs.js'
import { REPLAYS } from './picks.js'
import { close } from './player/unfinished.js'
import { Tile } from './tile.js'

/** Types a description and draws the answer shape by shape, as in the app while the AI is still writing. */
export function hero(stage) {
  const typed = stage.querySelector('.typed')
  const stream = stage.querySelector('.stream')
  const chips = stage.querySelector('.replays')
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches
  const tile = new Tile({ label: REPLAYS[0].prompt })
  stage.querySelector('.canvas').append(tile.element)
  let timeline
  let turn = 0

  async function play(index) {
    const { id, prompt } = REPLAYS[index]
    const mine = ++turn
    ;[...chips.children].forEach((chip, i) => chip.setAttribute('aria-pressed', i === index))
    timeline?.kill()
    const design = await load(id)
    if (mine !== turn) return
    tile.canvas.setAttribute('aria-label', prompt)
    if (calm) {
      typed.textContent = prompt
      tile.show(design)
      return
    }
    const text = JSON.stringify(design)
    const at = { letter: 0, sign: 0 }
    let last = null
    tile.design = { ...design, background: undefined, draw: [] }
    tile.shape()
    tile.grow(tile.design)
    typed.classList.add('typing')
    timeline = gsap.timeline({ onComplete: () => play((index + 1) % REPLAYS.length) })
      .to(at, { letter: prompt.length, duration: prompt.length * 0.036, ease: 'none', onUpdate: () => (typed.textContent = prompt.slice(0, Math.round(at.letter))) })
      .call(() => typed.classList.remove('typing'), null, '+=0.25')
      .call(() => animate(stage.querySelector('.send'), { scale: [0.8, 1] }, { type: 'spring', stiffness: 500, damping: 12 }))
      .to(at, {
        sign: text.length, duration: 5.2, ease: 'power1.inOut',
        onUpdate: () => {
          const end = Math.round(at.sign)
          // Read from the right, so that the newest signs are always in view.
          stream.textContent = `\u202d${text.slice(Math.max(end - 90, 0), end)}`
          const drawn = close(text.slice(0, end))
          if (drawn === last || !drawn) return
          last = drawn
          tile.grow(JSON.parse(drawn))
        },
      }, '+=0.3')
      .call(() => {
        stream.textContent = ''
        tile.entering = undefined
        tile.show(design, { entering: false })
        animate(tile.element, { scale: [1, 1.035, 1] }, { type: 'spring', stiffness: 300, damping: 15 })
      })
      .to({}, { duration: 6.5 })
  }

  REPLAYS.forEach(({ chip }, i) => {
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'chip'
    button.textContent = chip
    button.addEventListener('click', () => play(i))
    chips.append(button)
  })
  play(0)
  // Nobody watches it further down the page.
  new IntersectionObserver(([{ isIntersecting }]) => (isIntersecting ? timeline?.play() : timeline?.pause())).observe(stage)
}
