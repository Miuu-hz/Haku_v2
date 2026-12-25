// Checks that docs/dev/*.md still match the code and the design artifact. No dependencies.
//   node docs/dev/check.mjs                          report drift, exit 1 if any
//   node docs/dev/check.mjs --watch                  same, again on every file change
//   node docs/dev/check.mjs --artifact <dir>         compare a fresh artifact download with map.json
//   node docs/dev/check.mjs --artifact <dir> --write record it as reviewed
//   node docs/dev/check.mjs --selftest
// References the docs may use, always in backticks:
//   `Name.kt` or `dir/Name.kt#Symbol`   a repo file, by unique path suffix, and a word inside it
//   `NPage.dc.html`                     an artifact page listed in map.json
//   `plan:STATUS.md`                    a file in the plan folder next to the repo
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, readdirSync, watch, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const REF = /`(plan:)?([^`\s*<>{}|\\:]+\.(?:kts?|tsx?|mjs|mts|js|go|sql|css|html|json|xml|toml|md|py|sh|ttf|example))(?:#([^`\s]+))?`/g
const here = dirname(fileURLToPath(import.meta.url))
const root = join(here, '..', '..')

export function findDrift({ docs, files, read, pages, cover, planHas }) {
  const out = []
  const cited = {}
  for (const [doc, text] of Object.entries(docs)) {
    cited[doc] = new Set()
    text.split('\n').forEach((line, i) => {
      for (const [, plan, path, symbol] of line.matchAll(REF)) {
        const at = `${doc}:${i + 1}`
        if (plan) { if (!planHas(path)) out.push(`${at} plan file not found: ${path}`); continue }
        if (path.endsWith('.dc.html')) {
          cited[doc].add(path)
          if (!pages.includes(path)) out.push(`${at} artifact page not in map.json: ${path}`)
          continue
        }
        const exact = files.filter(f => f === path)
        const hits = exact.length ? exact : files.filter(f => f.endsWith('/' + path))
        if (hits.length !== 1) { out.push(`${at} ${hits.length ? 'ambiguous, add a folder' : 'file not found'}: ${path}`); continue }
        cited[doc].add(hits[0])
        if (symbol && !read(hits[0]).includes(symbol)) out.push(`${at} ${path} no longer contains ${symbol}`)
      }
    })
  }
  for (const [doc, patterns] of Object.entries(cover))
    for (const f of files.filter(f => patterns.some(p => new RegExp(p).test(f))))
      if (!cited[doc]?.has(f)) out.push(`${doc} does not mention ${f}`)
  for (const p of pages) if (!cited['FRONTEND-MAP.md']?.has(p)) out.push(`FRONTEND-MAP.md does not mention artifact page ${p}`)
  return out
}

function selftest() {
  const run = text => findDrift({
    docs: { 'BACKEND-MAP.md': text, 'FRONTEND-MAP.md': '`A.dc.html`' },
    files: ['x/AStore.kt', 'y/B.kt', 'z/B.kt'], read: () => 'class AStore', pages: ['A.dc.html'],
    cover: { 'BACKEND-MAP.md': ['Store\\.kt$'] }, planHas: p => p === 'ok.md',
  }).length
  const cases = [['`AStore.kt#AStore` `plan:ok.md`', 0], ['`AStore.kt#Gone`', 1], ['none', 1], ['`AStore.kt` `B.kt`', 1],
    ['`AStore.kt` `y/B.kt`', 0], ['`AStore.kt` `No.kt`', 1], ['`AStore.kt` `plan:no.md`', 1], ['`AStore.kt` `Z.dc.html`', 1]]
  for (const [text, want] of cases) if (run(text) !== want) throw new Error(`selftest: ${text} gave ${run(text)}, want ${want}`)
  console.log('selftest ok')
}

const mapFile = join(here, 'map.json')
const loadMap = () => JSON.parse(readFileSync(mapFile, 'utf8'))

function check() {
  const map = loadMap()
  const planDir = join(root, map.planDir)
  const drift = findDrift({
    docs: Object.fromEntries(readdirSync(here).filter(f => f.endsWith('.md')).map(f => [f, readFileSync(join(here, f), 'utf8')])),
    files: execFileSync('git', ['ls-files', '-co', '--exclude-standard'], { cwd: root, encoding: 'utf8', maxBuffer: 1 << 26 })
      .split('\n').filter(f => f && existsSync(join(root, f)))
      .concat('CLAUDE.md', 'docs/dev/ROADMAP.md'), // gitignored on purpose, git ls-files does not list them
    read: f => readFileSync(join(root, f), 'utf8'),
    pages: Object.keys(map.artifact.pages),
    cover: map.cover,
    planHas: p => !existsSync(planDir) || existsSync(join(planDir, p)), // another PC may not have the plan folder
  })
  console.log(drift.length ? `docs/dev drift: ${drift.length}\n` + drift.join('\n') : 'docs/dev matches the code')
  return drift.length
}

function artifact(dir, write) {
  const map = loadMap()
  const now = Object.fromEntries(readdirSync(dir).filter(f => f.endsWith('.dc.html')).sort()
    .map(f => [f, createHash('sha256').update(readFileSync(join(dir, f))).digest('hex')]))
  if (!Object.keys(now).length) throw new Error(`no .dc.html in ${dir}`)
  const old = map.artifact.pages
  const names = [...new Set([...Object.keys(old), ...Object.keys(now)])].filter(p => old[p] !== now[p])
  for (const p of names) console.log(`${!old[p] ? 'new' : !now[p] ? 'removed' : 'changed'} ${p}`)
  console.log(`${names.length} page(s) differ from map.json`)
  if (write) { map.artifact.pages = now; writeFileSync(mapFile, JSON.stringify(map, null, 2) + '\n') }
  return write ? 0 : names.length
}

const args = process.argv.slice(2)
const dir = args[args.indexOf('--artifact') + 1]
if (args.includes('--selftest')) selftest()
else if (args.includes('--artifact')) process.exitCode = artifact(dir, args.includes('--write')) ? 1 : 0
else if (args.includes('--watch')) {
  let timer
  check()
  watch(root, { recursive: true }, (_, f) => {
    if (!f || /(^|[\\/])(\.git|build|dist|node_modules|graphify-out|\.gradle|\.kotlin)([\\/]|$)/.test(f)) return
    clearTimeout(timer); timer = setTimeout(check, 500)
  })
} else process.exitCode = check() ? 1 : 0
