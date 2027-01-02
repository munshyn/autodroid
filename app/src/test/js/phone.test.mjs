// phone_music.js: a song tapped on the phone plays in the car, and the page is left as it was. Run: node --test app/src/test/js/phone.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const heard = {}, sent = []
let tick, layout = null, minimized = 0, loaded = ''
const button = { click: () => minimized++ }
const page = {
  document: {
    addEventListener: (type, act) => { (heard[type] ??= []).push(act) }, getElementById: id => id === 'movie_player' && loaded ? { getVideoData: () => ({ video_id: loaded }) } : null, getElementsByTagName: () => [], querySelectorAll: () => [],
    querySelector: what => what === 'ytmusic-app-layout' ? layout : what.includes('player-minimize-button') ? button : null,
  },
  remote: { cast: url => { sent.push(url); return true } }, setInterval: act => { tick = act },
}
page.window = page; page.top = page
vm.runInNewContext(readFileSync(new URL('../../main/assets/phone_music.js', import.meta.url), 'utf8'), page)

const row = { data: { playlistItemData: { videoId: 'blue' } }, querySelector: () => null }
const touch = (type, timeStamp, item = row) => {
  const e = { type, timeStamp, stopped: false, preventDefault() {}, stopImmediatePropagation() { this.stopped = true }, target: { closest: what => what.startsWith('ytmusic-responsive') ? item : null } }
  for (const act of heard[type] ?? []) act(e)
  return e.stopped
}
test('the page hears neither the tap nor the click of it, and the car gets the song once', () => {
  assert.equal(touch('tap', 1000), true)
  assert.equal(touch('click', 1010), true)
  assert.deepEqual(sent, ['https://music.youtube.com/watch?v=blue'])
  assert.equal(touch('tap', 3000), true)
  assert.equal(sent.length, 2)
})
test('a tap beside the songs stays the page’s', () => assert.equal(touch('tap', 5000, null), false))
test('the page’s own player leaves its lists to the fingers', () => {
  layout = { inert: true, hasAttribute: () => true }
  tick(); tick()
  assert.equal(layout.inert, false)
  assert.equal(minimized, 1)
})

test('a play button for what the page has loaded already is heard again, and only once', () => {
  const press = () => { touch('click', 9000, null); for (const act of heard.play) act({ target: { pause() {} } }); tick(); tick() }
  sent.length = 0
  loaded = 'green'
  tick(); tick()
  assert.equal(sent.length, 1)
  press()
  assert.equal(sent.length, 2)
  for (const act of heard.play) act({ target: {} })
  tick()
  assert.equal(sent.length, 2)
})
test('a play button for something new is heard once, though the page starts it after its id is there', () => {
  sent.length = 0
  touch('click', 20000, null)
  loaded = 'red'
  tick()
  for (const act of heard.play) act({ target: {} })
  tick(); tick()
  assert.deepEqual(sent, ['https://music.youtube.com/watch?v=red'])
})
test('YouTube’s lists get their download buttons though the page never has time', () => {
  let scans = 0
  const document = { addEventListener() {}, getElementById: () => ({}), getElementsByTagName: () => [], documentElement: {}, hidden: false, querySelectorAll: () => { scans++; return [] } }
  const page = { document, location: { pathname: '/', href: 'https://m.youtube.com/' }, remote: { saved: () => '[]' }, setInterval() {}, setTimeout: act => act(),
    requestIdleCallback: (act, how) => { if (how?.timeout) act() }, MutationObserver: class { observe() {} } }
  page.window = page; page.top = page
  vm.runInNewContext(readFileSync(new URL('../../main/assets/phone.js', import.meta.url), 'utf8').replace('{{names}}', '{}'), page)
  assert.ok(scans > 0)
})
