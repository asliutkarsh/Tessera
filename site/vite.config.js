import { readdirSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vite'
import { KINDS, KNOWS, MOSAIC, REPLAYS } from './src/picks.js'

/** The widgets of the app itself. The page plays the same files. */
const ASSETS = process.env.WIDGETS ?? fileURLToPath(new URL('../app/src/main/assets', import.meta.url))
const read = (path) => JSON.parse(readFileSync(`${ASSETS}/${path}`, 'utf8'))
const { themes, widgets: all } = read('gallery.json')
/** The signs that drawings can use, by name. */
const icons = Object.fromEntries(
  readFileSync(fileURLToPath(new URL('../core/src/main/resources/dev/tessera/core/motion/icons.txt', import.meta.url)), 'utf8')
    .split('\n').filter(Boolean).map((line) => [line.slice(0, line.indexOf(' ')), line.slice(line.indexOf(' ') + 1)]),
)

/** What stands at the top and at the end of every page. */
const part = (name) => readFileSync(fileURLToPath(new URL(`src/parts/${name}.html`, import.meta.url)), 'utf8').trim()

/** The widgets that every visitor sees come with the page. The others are fetched one by one. */
const first = {}
function add(id) {
  if (first[id]) return
  first[id] = read(`motions/${id}.json`)
  first[id].stack?.forEach(add)
}
for (const { id } of [...REPLAYS, ...KINDS, ...KNOWS, ...MOSAIC.map((id) => ({ id }))]) add(id)

const widgets = {
  name: 'widgets',
  resolveId: (id) => (id === 'virtual:gallery' ? '\0gallery' : null),
  load: (id) => (id === '\0gallery' ? `export const themes = ${JSON.stringify(themes)}, widgets = ${JSON.stringify(all)}, first = JSON.parse(${JSON.stringify(JSON.stringify(first))})` : null),
  transformIndexHtml: { order: 'pre', handler: (html) => html.replace('%TOP%', part('top')).replace('%END%', part('end')).replaceAll('%COUNT%', all.length) },
  configureServer: ({ middlewares }) => {
    middlewares.use('/icons.json', (_, response) => response.end(JSON.stringify(icons)))
    middlewares.use('/samples/', (request, response, next) => {
      const name = request.url.slice(1)
      if (!/^(photo|cover)\d\.webp$/.test(name)) return next()
      response.end(readFileSync(`${ASSETS}/samples/${name}`))
    })
    middlewares.use('/widgets/', (request, response, next) => {
      const name = request.url.slice(1).split('?')[0]
      if (!/^[a-z0-9-]+\.json$/.test(name)) return next()
      response.setHeader('content-type', 'application/json')
      response.end(JSON.stringify(read(`motions/${name}`)))
    })
  },
  generateBundle() {
    this.emitFile({ type: 'asset', fileName: 'icons.json', source: JSON.stringify(icons) })
    for (const name of readdirSync(`${ASSETS}/samples`)) this.emitFile({ type: 'asset', fileName: `samples/${name}`, source: readFileSync(`${ASSETS}/samples/${name}`) })
    for (const name of readdirSync(`${ASSETS}/motions`).filter((it) => it.endsWith('.json'))) {
      this.emitFile({ type: 'asset', fileName: `widgets/${name}`, source: JSON.stringify(read(`motions/${name}`)) })
    }
  },
}

const pages = ['index.html', 'w/index.html', 'community/index.html'].map((it) => fileURLToPath(new URL(it, import.meta.url)))

export default defineConfig({ plugins: [widgets], build: { target: 'es2022', assetsInlineLimit: 0, rolldownOptions: { input: pages } } })
