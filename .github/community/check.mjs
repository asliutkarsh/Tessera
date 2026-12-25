// Looks at the widget in an issue. Everything in it comes from a stranger, and is only ever treated as text.
import { createHash } from 'node:crypto'
import { PAGE } from '../../site/src/about.js'
import { LinkError, nameOf, pages, readLink, uses } from '../../site/src/share.js'

/** The label of the field in ISSUE_TEMPLATE/widget.yml, which GitHub writes above the answer. */
export const FIELD = 'Link to your widget'
const LINK = new RegExp(`^${PAGE.replaceAll('.', '\\.')}/w/?#([\\w-]+)$`)
/** GitHub allows 65,536 characters in a comment, and the link is in there with everything else. The largest widget of the app has 7,500. */
const MAX_LINK = 30_000
const MAX_LINES = 40
const MAX_LINE = 250

const PROBLEMS = {
  empty: 'There is no link to a widget in the text above. It starts with ' + `${PAGE}/w/#`,
  damaged: 'The link is damaged. Copy it from the app again, and leave nothing out',
  large: 'There is more in this link than the community takes',
}

/** Without characters that cannot be seen, of which some turn the words around them. One of them holds emoji together. */
export const clean = (text) => String(text).replace(/(?!\u200D)[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]+/gu, ' ').trim()

/** The drawing in the text of an issue, as it would be published. */
export async function submission(body) {
  const answer = (body ?? '').replaceAll('\r', '').split(/^### /m).find((it) => it.startsWith(`${FIELD}\n`))?.slice(FIELD.length)
  const packed = answer?.split(/\s+/).map((it) => LINK.exec(it)?.[1]).find(Boolean)
  if (!packed) return { problem: PROBLEMS[answer?.includes('/w/') ? 'damaged' : 'empty'] }
  if (packed.length > MAX_LINK) return { problem: PROBLEMS.large }
  try {
    const drawing = await readLink(packed)
    const json = JSON.stringify(drawing)
    return { packed, drawing, json, sha256: createHash('sha256').update(json).digest('hex') }
  } catch (e) {
    if (e instanceof LinkError) return { problem: PROBLEMS[e.kind] ?? PROBLEMS.damaged }
    throw e
  }
}

/** Everything that somebody can read in it, with what is only shown now and then, and what nobody sees but is published too. */
function texts(json, key = '') {
  if (Array.isArray(json)) return json.flatMap((it) => texts(it, key))
  if (typeof json === 'object' && json !== null) return Object.entries(json).flatMap(([name, it]) => texts(it, name))
  if (typeof json !== 'string') return []
  const quoted = [...json.matchAll(/'([^']*)'|"([^"]*)"/g)].map(([, one, other]) => one ?? other)
  const written = /^(text|label|sample|name|description|author|comment|version|id)$/.test(key) ? [json.replace(/\{[^{}]*\}/g, '…')] : []
  return [...written, ...quoted].filter((it) => /\p{L}/u.test(it) && !/^#[0-9a-f]+$/i.test(it))
}

const addresses = (json) => [...JSON.stringify(json).matchAll(/https?:\/\/[^\s'"\\]+/gi)].map(([it]) => it)
const short = (list) => [...new Set(list.map(clean).filter(Boolean).map((it) => (it.length > MAX_LINE ? `${it.slice(0, MAX_LINE)}… (${it.length} characters)` : it)))]

/** `paint` draws it as the app does and says what is wrong with it, see core/src/community. */
export async function check(body, paint) {
  const { problem, drawing, json, sha256 } = await submission(body)
  if (problem) return { mistakes: [problem] }
  const { mistakes, notes } = await paint(json)
  const opened = pages(drawing)
  const all = short(texts(drawing))
  return {
    sha256,
    name: clean(nameOf(drawing)),
    size: drawing.size,
    mistakes: short([...mistakes, ...opened.filter((it) => it.isPrivate).map((it) => `A tap would tell a web page something that only the phone knows: ${it.order}`)]),
    uses: short(uses(drawing)),
    look: short([...addresses(drawing), ...opened.map((it) => `Tapped: ${it.order}`), ...notes]).slice(0, MAX_LINES),
    texts: all.slice(0, MAX_LINES),
    more: Math.max(all.length - MAX_LINES, 0),
  }
}
