// ads.js in a page of its own (a bare VM), with answers like YouTube's.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const script = readFileSync(new URL('../../main/assets/ads.js', import.meta.url), 'utf8')
const ADS = { adPlacements: [1], adSlots: [2], playerAds: [3], adBreakHeartbeatParams: 'p' }
const REST = { videoDetails: { videoId: 'abc' }, streamingData: { formats: [1] } }
const FULL = { ...REST, ...ADS }

// on: the setting; null: a page without the app.
const open = on => {
  const page = vm.createContext(on === null ? {} : { droid: { on: key => key === 'skipAds' && on } })
  vm.runInContext('var window = globalThis; class Response { constructor(o) { this.o = o } json() { return Promise.resolve(this.o) } }', page)
  vm.runInContext(script, page)
  const plain = x => JSON.parse(JSON.stringify(x))
  return {
    parse: x => { page.text = JSON.stringify(x); return plain(vm.runInContext('JSON.parse(text)', page)) },
    json: async x => { page.body = plain(x); return plain(await vm.runInContext('new Response(body).json()', page)) },
    first: x => { page.body = plain(x); return plain(vm.runInContext('ytInitialPlayerResponse = body; window.ytInitialPlayerResponse', page)) },
  }
}
const ways = ['parse', 'json', 'first']

for (const way of ways) {
  test(way + ': no ads, all else stays', async () => assert.deepEqual(await open(true)[way](FULL), REST))
  test(way + ': also without the app', async () => assert.deepEqual(await open(null)[way](FULL), REST))
  test(way + ': the setting is off', async () => assert.deepEqual(await open(false)[way](FULL), FULL))
  test(way + ': inside a larger answer, or a list', async () => {
    assert.deepEqual(await open(true)[way]({ playerResponse: FULL }), { playerResponse: REST })
    assert.deepEqual(await open(true)[way]([{ playerResponse: FULL }, { next: ADS }]), [{ playerResponse: REST }, { next: ADS }])
  })
}
test('what is no answer of the player stays as it is', () => {
  for (const x of [42, 'adPlacements', null, true, [], [ADS], { a: { adPlacements: 1 } }]) assert.deepEqual(open(true).parse(x), x)
})
