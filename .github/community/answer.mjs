// The one comment below a widget that says what was found. It also remembers which drawing was looked at.
import { randomBytes } from 'node:crypto'
import { PAGE } from '../../site/src/about.js'
import { submission } from './check.mjs'

const BOT = 'github-actions[bot]'
const MARK = '<!-- tessera-widget'

/** Inside a block of code nothing is a link, a mention, a picture or HTML. Only backticks could end it. */
const block = (title, lines) => (lines?.length ? [`**${title}**`, ['```text', ...lines.map((it) => it.replaceAll('`', "'")), '```'].join('\n')] : [])

/**
 * The author can change the widget at any time, also between the moment somebody looks at it and the moment they approve it. So every
 * drawing gets a [code] of its own by chance, and only who has seen this comment about this drawing can write it.
 */
export function comment({ sha256, name, size, mistakes, uses, look, moreToLook, texts, more }, packed, code) {
  const isGood = !mistakes.length
  return [
    `${MARK}${isGood ? ` sha256=${sha256} code=${code}` : ''} -->`,
    isGood ? `**This widget can be published.** Somebody who looks after the community looks at it first, and then answers with \`/approve ${code}\`.`
      : '**This widget cannot be published like this.** Change it in the app, share it again, and put the new link into the text above. This comment then changes by itself.',
    ...block('What is wrong', mistakes),
    ...(packed ? [`[See it move](${PAGE}/w/#${packed})`] : []),
    ...block('Name and size', name && [`${name} (${size.join(' by ')})`]),
    ...block('What it does', uses),
    ...block(`Look at these${moreToLook ? `, without ${moreToLook} more` : ''}`, look),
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
    if (comments.length < 100) {
      const [, sha256 = null, code = null] = /^<!-- tessera-widget sha256=([0-9a-f]{64}) code=([0-9a-f]{8}) -->/.exec(last?.body) ?? []
      return last && { id: last.id, sha256, code }
    }
  }
}

export async function answer(github, { issue }, result) {
  const { packed } = await submission(issue.body)
  const before = await found(github, issue.number)
  const isSame = before?.sha256 && before.sha256 === result.sha256
  const body = comment(result, packed, isSame ? before.code : randomBytes(4).toString('hex'))
  if (before) await github('PATCH', `issues/comments/${before.id}`, { body })
  else await github('POST', `issues/${issue.number}/comments`, { body })
}
