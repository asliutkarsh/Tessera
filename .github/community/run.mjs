// What the workflow starts: `node run.mjs check`, `answer` or `gallery`.
import { execFileSync } from 'node:child_process'
import { appendFileSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { answer } from './answer.mjs'
import { check } from './check.mjs'
import { labelled } from './gallery.mjs'

const { GITHUB_API_URL, GITHUB_EVENT_PATH, GITHUB_OUTPUT, GITHUB_REPOSITORY, GITHUB_TOKEN, RESULT } = process.env
const event = JSON.parse(readFileSync(GITHUB_EVENT_PATH, 'utf8'))

/** Only its own words get into the log. */
function paint(json) {
  const place = mkdtempSync(join(tmpdir(), 'widget-'))
  const [drawing, report] = ['drawing.json', 'report.json'].map((it) => join(place, it))
  writeFileSync(drawing, json)
  execFileSync('./gradlew', [':core:checkWidget', '--quiet', `-Pdrawing=${drawing}`, `-Preport=${report}`], { stdio: 'inherit' })
  return JSON.parse(readFileSync(report, 'utf8'))
}

async function github(method, path, body) {
  const response = await fetch(`${GITHUB_API_URL}/repos/${GITHUB_REPOSITORY}/${path}`, {
    method,
    headers: { accept: 'application/vnd.github+json', authorization: `Bearer ${GITHUB_TOKEN}`, 'x-github-api-version': '2022-11-28' },
    ...(body && { body: JSON.stringify(body) }),
  })
  if (!response.ok) throw Object.assign(new Error(`${method} ${path.split('?')[0]} was answered with ${response.status}`), { status: response.status })
  return response.status === 204 ? null : response.json()
}

const jobs = {
  // One line, because JSON has no line breaks of its own.
  check: async () => appendFileSync(GITHUB_OUTPUT, `result=${JSON.stringify(await check(event.issue.body, paint))}\n`),
  answer: () => answer(github, event, JSON.parse(RESULT)),
  gallery: () => labelled(github, event),
}
await jobs[process.argv[2]]()
