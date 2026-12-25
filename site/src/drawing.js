import { Tile } from './tile.js'

/** What stands between two brackets can be changed. */
const SOURCE = `{
  "size": [360, 170],
  "background": { "linear": [0, 0, 0, 170], "colors": ["[#1B2560]", "[#F2876B]"] },
  "draw": [
    { "type": "circle", "cx": [268], "cy": "62 + [6] * sin(t)", "r": [30], "fill": "[#FFE2A8]" },
    { "type": "wave", "y": 112, "height": [7], "length": [140], "speed": [24], "fill": "[#31539B]" },
    { "type": "path", "d": "M-36 0 H36 L23 17 H-23 Z M-3 -6 V-54 L-31 -6 Z M4 -6 V-46 L27 -6 Z",
      "translate": ["150 + [40] * sin(t / 3)", "116 + 5 * sin(t * 1.6)"],
      "rotate": "[6] * sin(t * 1.6 + 1)", "fill": "[#FFF6E8]" },
    { "type": "wave", "y": 129, "height": [8], "length": [110], "speed": [40], "fill": "[#142C66]" },
    { "type": "text", "x": 24, "y": 50, "text": "{time}", "size": [34], "weight": 700, "fill": "#FFF6E8" }
  ]
}`

export function drawing(section) {
  const code = section.querySelector('code')
  const parts = SOURCE.split(/\[(#[\dA-F]{6}|\d+)\]/).map((part, i) => {
    if (i % 2 === 0) {
      code.insertAdjacentHTML('beforeend', part.replace(/"(\w+)":/g, '<b>"$1"</b>:'))
      return () => part
    }
    const name = /"(\w+)": ?[^:]*$/.exec(code.textContent)?.[1] ?? 'number'
    return part.startsWith('#') ? swatch(code, part, name) : dial(code, Number(part), name)
  })
  const design = () => JSON.parse(parts.map((part) => part()).join(''))
  const tile = new Tile({ design: { ...design(), name: 'A boat on the waves in front of the evening sun' } })
  section.querySelector('.drawing-tile').append(tile.element)
  code.addEventListener('input', () => tile.grow(design()))
}

function swatch(code, value, name) {
  const input = Object.assign(document.createElement('input'), { type: 'color', value: value.toLowerCase() })
  input.setAttribute('aria-label', `${name}, a colour`)
  code.append(input)
  return () => input.value
}

/** A number that can be typed, and dragged to either side. */
function dial(code, value, name) {
  const input = Object.assign(document.createElement('input'), { type: 'number', min: 0, max: 360, step: 1, value })
  input.setAttribute('aria-label', name)
  const fit = () => input.style.setProperty('--n', Math.max(input.value.length, 1))
  fit()
  let from = null
  input.addEventListener('input', fit)
  input.addEventListener('pointerdown', (event) => {
    from = { x: event.clientX, value: input.valueAsNumber || 0 }
    input.setPointerCapture(event.pointerId)
  })
  input.addEventListener('pointermove', (event) => {
    if (!from || Math.abs(event.clientX - from.x) < 3) return
    const step = Math.max(value / 60, 0.25)
    input.value = Math.min(Math.max(Math.round(from.value + (event.clientX - from.x) * step), 0), 360)
    input.dispatchEvent(new Event('input', { bubbles: true }))
  })
  for (const end of ['pointerup', 'pointercancel']) input.addEventListener(end, () => (from = null))
  code.append(input)
  return () => String(input.valueAsNumber || 0)
}
