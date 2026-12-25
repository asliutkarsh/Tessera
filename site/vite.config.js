import { readdirSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vite'
import { CONTACT, PAGE } from './src/about.js'
import { KINDS, KNOWS, MOSAIC, REPLAYS } from './src/picks.js'

const file = (path) => fileURLToPath(new URL(path, import.meta.url))

/** The widgets of the app itself. The page plays the same files. */
const ASSETS = process.env.WIDGETS ?? file('../app/src/main/assets')
const read = (path) => JSON.parse(readFileSync(`${ASSETS}/${path}`, 'utf8'))
const { themes, widgets: all } = read('gallery.json')
/** The signs that drawings can use, by name. */
const icons = Object.fromEntries(
  readFileSync(file('../core/src/main/resources/dev/tessera/core/motion/icons.txt'), 'utf8')
    .split('\n').filter(Boolean).map((line) => [line.slice(0, line.indexOf(' ')), line.slice(line.indexOf(' ') + 1)]),
)

/** What is the same on every page. */
const part = (name) => readFileSync(file(`src/parts/${name}.html`), 'utf8').trim()

/** The release that can be downloaded, from where the app has it too. */
const version = /appVersion = "([\d.]+)"/.exec(readFileSync(file('../app/build.gradle.kts'), 'utf8'))[1]
const released = new RegExp(`^## \\[${version.replaceAll('.', '\\.')}\\] - (\\d{4}-\\d\\d-\\d\\d)$`, 'm').exec(readFileSync(file('../CHANGELOG.md'), 'utf8'))?.[1]
if (!released) throw new Error(`CHANGELOG.md has no heading with a date for version ${version}`)
const date = new Date(released).toLocaleDateString('en-GB', { dateStyle: 'long', timeZone: 'UTC' })

/** What search engines are told about the app. */
const app = {
  '@context': 'https://schema.org',
  '@type': 'SoftwareApplication',
  name: 'Tessera',
  description: 'Describe a widget, watch an AI draw it, and put it on your Android home screen, where it keeps moving.',
  url: `${PAGE}/`,
  image: `${PAGE}/icon-512.png`,
  screenshot: `${PAGE}/share.png`,
  applicationCategory: 'UtilitiesApplication',
  operatingSystem: 'Android 8.0 or later',
  softwareVersion: version,
  dateModified: released,
  downloadUrl: 'https://github.com/asliutkarsh/Tessera/releases/latest',
  license: 'https://www.apache.org/licenses/LICENSE-2.0',
  offers: { '@type': 'Offer', price: 0, priceCurrency: 'USD' },
}

const mail = `<a href="mailto:${CONTACT}">${CONTACT}</a>`
const words = {
  TOP: part('top'), END: part('end'), HEAD: part('head'), COUNT: all.length, VERSION: version, RELEASED: `<time datetime="${released}">${date}</time>`, APP: JSON.stringify(app),
  CONTACT: CONTACT && ` ${mail}`, OR_CONTACT: CONTACT && `, or write to ${mail}`, PAGE,
}
/** The words can have others in them, so those come later. */
const filled = (html) => Object.entries(words).reduce((text, [name, word]) => text.replaceAll(`%${name}%`, () => word), html)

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
  transformIndexHtml: { order: 'pre', handler: filled },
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
    this.emitFile({ type: 'asset', fileName: 'robots.txt', source: `User-agent: *\nAllow: /\n\nSitemap: ${PAGE}/sitemap.xml\n` })
    const urls = pages.map((it) => it.replace(/index\.html$/, '')).filter((it) => !UNLISTED.includes(it)).map((it) => `  <url><loc>${PAGE}/${it}</loc></url>\n`)
    this.emitFile({ type: 'asset', fileName: 'sitemap.xml', source: `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n${urls.join('')}</urlset>\n` })
    for (const name of readdirSync(`${ASSETS}/samples`)) this.emitFile({ type: 'asset', fileName: `samples/${name}`, source: readFileSync(`${ASSETS}/samples/${name}`) })
    for (const name of readdirSync(`${ASSETS}/motions`).filter((it) => it.endsWith('.json'))) {
      this.emitFile({ type: 'asset', fileName: `widgets/${name}`, source: JSON.stringify(read(`motions/${name}`)) })
    }
  },
}

const pages = ['index.html', 'community/index.html', 'privacy/index.html', 'w/index.html', '404.html']
/** Without a widget in its address, there is nothing to find on the page for shared ones. */
const UNLISTED = ['w/', '404.html']

export default defineConfig({ plugins: [widgets], build: { target: 'es2022', assetsInlineLimit: 0, rolldownOptions: { input: pages.map(file) } } })
