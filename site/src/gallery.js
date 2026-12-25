import { gsap } from 'gsap'
import { Flip } from 'gsap/Flip'
import { ScrollTrigger } from 'gsap/ScrollTrigger'
import { themes as names, widgets } from 'virtual:gallery'
import { load } from './designs.js'
import { lively, Tile } from './tile.js'

gsap.registerPlugin(Flip)
const PAGE = 24

export function gallery(section) {
  const shelf = section.querySelector('.shelf')
  const more = section.querySelector('.more')
  const count = section.querySelector('.count')
  const search = section.querySelector('#search')
  const themes = section.querySelector('#themes')
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches
  const figures = new Map()
  const state = { theme: 'All', words: '', limit: PAGE }

  function figure(widget) {
    if (figures.has(widget.id)) return figures.get(widget.id)
    const element = document.createElement('figure')
    element.className = widget.width < 300 ? 'small' : widget.height < 300 ? 'wide' : 'large'
    const tile = new Tile({ read: () => load(widget.id), label: `${widget.name}: ${widget.words.join(', ')}` })
    tile.element.style.aspectRatio = `${widget.width} / ${widget.height}`
    tile.element.style.setProperty('--round', `${(24 / widget.width) * 100}% / ${(24 / widget.height) * 100}%`)
    const caption = document.createElement('figcaption')
    caption.textContent = widget.name
    element.append(tile.element, caption)
    lively(tile.element)
    figures.set(widget.id, element)
    return element
  }

  const matches = ({ name, theme, more = [], words }) => {
    if (state.theme !== 'All' && theme !== state.theme && !more.includes(state.theme)) return false
    const all = [name, theme, ...more, ...words].join(' ').toLowerCase()
    return state.words.split(/\s+/).every((word) => all.includes(word))
  }

  function show({ moving = !calm } = {}) {
    const isCalled = ({ name }) => state.words !== '' && name.toLowerCase().startsWith(state.words)
    const found = widgets.filter(matches).sort((a, b) => isCalled(b) - isCalled(a))
    const shown = found.slice(0, state.limit).map(figure)
    const before = moving && Flip.getState([...shelf.children])
    shelf.replaceChildren(...shown)
    more.hidden = found.length <= state.limit
    count.textContent = found.length === widgets.length ? '' : found.length === 0 ? 'Nothing here yet. In the app you can describe it and have it drawn.' : `${found.length} ${found.length === 1 ? 'widget' : 'widgets'}`
    if (before) {
      Flip.from(before, {
        targets: shown, duration: 0.55, ease: 'power3.inOut', scale: true, absolute: false,
        onEnter: (elements) => gsap.fromTo(elements, { opacity: 0, scale: 0.7 }, { opacity: 1, scale: 1, duration: 0.45, ease: 'back.out(1.4)', stagger: 0.012, clearProps: 'transform,opacity' }),
      })
    }
    ScrollTrigger.refresh()
  }

  for (const theme of ['All', ...names]) {
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'chip'
    button.textContent = theme
    button.setAttribute('aria-pressed', theme === state.theme)
    button.addEventListener('click', () => {
      Object.assign(state, { theme, limit: PAGE })
      ;[...themes.children].forEach((it) => it.setAttribute('aria-pressed', it === button))
      show()
    })
    themes.append(button)
  }
  search.addEventListener('input', () => {
    Object.assign(state, { words: search.value.trim().toLowerCase(), limit: PAGE })
    show()
  })
  more.addEventListener('click', () => {
    const first = state.limit
    state.limit += PAGE
    show({ moving: false })
    shelf.children[first]?.querySelector('button')?.focus({ preventScroll: true })
  })
  show({ moving: false })
}
