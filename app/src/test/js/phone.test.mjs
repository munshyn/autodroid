// phone_music.js: a song tapped on the phone plays in the car, and the page is left as it was. Run: node --test app/src/test/js/phone.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const heard = {}, sent = []
let tick, layout = null, minimized = 0
const button = { click: () => minimized++ }
const page = {
  document: {
    addEventListener: (type, act) => { (heard[type] ??= []).push(act) }, getElementById: () => null, getElementsByTagName: () => [], querySelectorAll: () => [],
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
