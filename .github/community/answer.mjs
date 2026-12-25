// The one comment below a widget that says what was found. It also remembers which drawing was looked at.
import { PAGE } from '../../site/src/about.js'
import { submission } from './check.mjs'

const BOT = 'github-actions[bot]'
const MARK = '<!-- tessera-widget'

/** Inside a block of code nothing is a link, a mention, a picture or HTML. Only backticks could end it. */
const block = (title, lines) => (lines?.length ? [`**${title}**`, ['```text', ...lines.map((it) => it.replaceAll('`', "'")), '```'].join('\n')] : [])

export function comment({ sha256, name, size, mistakes, uses, look, texts, more }, packed) {
  const isGood = !mistakes.length
  return [
    `${MARK}${isGood ? ` sha256=${sha256}` : ''} -->`,
    isGood ? '**This widget can be published.** Somebody looks at it first, and sets the label `approved`.'
      : '**This widget cannot be published like this.** Change it in the app, share it again, and put the new link into the text above. This comment then changes by itself.',
    ...block('What is wrong', mistakes),
    ...(packed ? [`[See it move](${PAGE}/w/#${packed})`] : []),
    ...block('Name and size', name && [`${name} (${size.join(' by ')})`]),
    ...block('What it does', uses),
    ...block('Look at these', look),
    ...block(`Its words${more ? `, without ${more} more` : ''}`, texts),
    ...(sha256 ? [`SHA-256 of the drawing: \`${sha256}\``] : []),
  ].join('\n\n')
}

/** The last comment that this workflow wrote about what it found. */
export async function found(github, number) {
  let last = null
  for (let page = 1; ; page++) {
    const comments = await github('GET', `issues/${number}/comments?per_page=100&page=${page}`)
    last = comments.findLast((it) => it.user?.login === BOT && it.body.startsWith(MARK)) ?? last
    if (comments.length < 100) return last && { id: last.id, sha256: /^<!-- tessera-widget sha256=([0-9a-f]{64}) -->/.exec(last.body)?.[1] ?? null }
  }
}

export async function answer(github, { issue }, result) {
  const { packed } = await submission(issue.body)
  const body = comment(result, packed)
  const before = await found(github, issue.number)
  if (before) await github('PATCH', `issues/comments/${before.id}`, { body })
  else await github('POST', `issues/${issue.number}/comments`, { body })
}
