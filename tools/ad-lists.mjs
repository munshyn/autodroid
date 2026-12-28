// Fetches the filter lists that come with the app (app/src/main/assets/ads): node tools/ad-lists.mjs
import { readFileSync, writeFileSync } from 'node:fs'
import { gzipSync } from 'node:zlib'

const at = new URL('../app/src/main/assets/ads/', import.meta.url)
const lists = await Promise.all(readFileSync(new URL('sources.txt', at), 'utf8').trim().split(/\s+/).map(async url => {
  const r = await fetch(url), text = await r.text()
  if (!r.ok || text.split('\n').length < 100) throw new Error(`${url}: ${r.status}`)
  // Remarks and rules that change a page's scripts are of no use to the app, see AdRules.kt.
  return text.split('\n').map(l => l.trim()).filter(l => l && (l[0] !== '!' || l.startsWith('!#')) && !l.includes('#+js(')).join('\n')
}))
writeFileSync(new URL('lists.bin', at), gzipSync(lists.join('\n') + '\n', { level: 9 }))
console.log(lists.reduce((n, l) => n + l.split('\n').length, 0), 'rules')
