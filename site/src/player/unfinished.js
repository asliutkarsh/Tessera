// A drawing that is still being written, closed after its last complete shape: core/…/motion/Unfinished.kt.

/** The JSON up to the last shape that is complete, or null as long as there is none. */
export function close(text) {
  const open = []
  let inString = false
  let end = -1
  let closing = ''
  for (let i = 0; i < text.length; i++) {
    const char = text[i]
    if (char === '\\') {
      if (inString) i++
    } else if (char === '"') {
      inString = !inString
    } else if (inString) {
      continue
    } else if (char === '{' || char === '[') {
      open.push(char === '{' ? '}' : ']')
    } else if (char === '}' || char === ']') {
      open.pop()
      if (!open.length) return text.slice(0, i + 1)
      if (char === '}' && open.at(-1) === ']') {
        end = i + 1
        closing = open.toReversed().join('')
      }
    }
  }
  return end < 0 ? null : text.slice(0, end) + closing
}
