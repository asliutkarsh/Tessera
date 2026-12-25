// Puts a widget on the branch that the gallery is read from, or takes it off again.
import { PAGE } from '../../site/src/about.js'
import { nameOf } from '../../site/src/share.js'
import { found } from './answer.mjs'
import { clean, submission } from './check.mjs'

const BRANCH = 'community'
const TRIES = 10

/** What a widget is found by, next to its name. Made from what it reads, so that nobody can write anything here. */
const WORDS = {
  weather: ['weather'], rest: ['numbers'], feed: ['news'], counter: ['counter'], steps: ['steps', 'health'], calendar: ['calendar'], device: ['battery', 'phone'],
  music: ['music'], sleep: ['sleep', 'health'], heart: ['pulse', 'heart', 'health'], workouts: ['sport', 'health'], text: ['note'], list: ['list'], date: ['countdown'],
  photos: ['photo'], apps: ['apps'], contacts: ['people'], timer: ['timer'],
}

const endOf = (number) => `-${number}`

export function idOf(name, number) {
  const words = name.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').slice(0, 60 - endOf(number).length).replace(/^-+|-+$/g, '')
  return (words || 'widget') + endOf(number)
}

function entry({ drawing }, { number, user }) {
  const name = clean(nameOf(drawing)) || 'Widget'
  const [width, height] = drawing.size
  const cards = drawing.stack ?? [drawing]
  const words = new Set(cards.flatMap(({ data = {} }) => Object.values(data).flatMap(({ type }) => WORDS[type] ?? [])))
  if (/\b(hour|minute)\b/.test(JSON.stringify(cards))) words.add('clock')
  return { id: idOf(name, number), name, by: user.login, width, height, words: [...words], added: new Date().toISOString().slice(0, 10) }
}

/**
 * Changes the branch, or makes it. Another run may do so at the same time: then GitHub refuses this commit, because it does not
 * follow the last one any more, and it is made again on top of what is there now.
 */
async function change(github, number, message, widget, json) {
  for (let i = 0; ; i++) {
    const missing = (e) => {
      if (e.status === 404) return null
      throw e
    }
    const parent = (await github('GET', `git/ref/heads/${BRANCH}`).catch(missing))?.object.sha
    let base
    let widgets = []
    if (parent) {
      base = (await github('GET', `git/commits/${parent}`)).tree.sha
      const file = (await github('GET', `git/trees/${base}`)).tree.find((it) => it.path === 'index.json')
      widgets = JSON.parse(Buffer.from((await github('GET', `git/blobs/${file.sha}`)).content, 'base64').toString()).widgets
    }
    const before = widgets.filter((it) => it.id.endsWith(endOf(number)))
    if (!widget && !before.length) return false
    const file = (path, content) => ({ path, mode: '100644', type: 'blob', content })
    const next = [...(widget ? [widget] : []), ...widgets.filter((it) => !before.includes(it))]
    const tree = await github('POST', 'git/trees', {
      ...(base && { base_tree: base }),
      tree: [
        file('index.json', `${JSON.stringify({ widgets: next }, null, 1)}\n`),
        ...before.filter((it) => it.id !== widget?.id).map((it) => ({ ...file(`widgets/${it.id}.json`), sha: null })),
        ...(widget ? [file(`widgets/${widget.id}.json`, json)] : []),
      ],
    })
    const commit = await github('POST', 'git/commits', { message, tree: tree.sha, parents: parent ? [parent] : [] })
    try {
      if (parent) await github('PATCH', `git/refs/heads/${BRANCH}`, { sha: commit.sha, force: false })
      else await github('POST', 'git/refs', { ref: `refs/heads/${BRANCH}`, sha: commit.sha })
      return true
    } catch (e) {
      if (![409, 422].includes(e.status) || i === TRIES) throw e
      await new Promise((done) => setTimeout(done, Math.random() * 200 * (i + 1)))
    }
  }
}

/** A label was set: `approved` or `removed`. */
export async function labelled(github, { issue, label, sender }) {
  const { number } = issue
  const say = (body) => github('POST', `issues/${number}/comments`, { body })
  const unlabel = (name) => github('DELETE', `issues/${number}/labels/${name}`).catch((e) => {
    if (e.status !== 404) throw e
  })
  // Somebody who may only sort issues can set labels, too.
  const { permission } = await github('GET', `collaborators/${encodeURIComponent(sender.login)}/permission`)
  if (!['admin', 'write'].includes(permission)) {
    await unlabel(label.name)
    return say(`Only somebody who can write to this repository can set the label \`${label.name}\`.`)
  }
  if (label.name === 'removed') {
    const wasThere = await change(github, number, `Remove the widget of #${number}`)
    await unlabel('approved')
    if (wasThere) await say('This widget is not in the community any more. It can take some minutes until everybody sees that.')
    return github('PATCH', `issues/${number}`, { state: 'closed', state_reason: 'not_planned' })
  }
  const [checked, sent] = [await found(github, number), await submission(issue.body)]
  if (!checked?.sha256 || checked.sha256 !== sent.sha256) {
    await unlabel('approved')
    return say('Nothing was published, because the link above is not the one that was looked at. Wait until the comment with the check is up to date, look at the widget again, and set `approved` once more.')
  }
  const widget = entry(sent, issue)
  await change(github, number, `Publish ${widget.id}`, widget, sent.json)
  await unlabel('removed')
  await say(`Your widget is in the community now: ${PAGE}/community/#${widget.id}\n\nIt can take some minutes until everybody sees it. To take it back, write a comment here.`)
  return github('PATCH', `issues/${number}`, { state: 'closed', state_reason: 'completed' })
}
