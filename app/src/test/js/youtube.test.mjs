// youtube.js and player.js ask YouTube for no more than 30 frames a second when the setting for 60 is off. Run: node --test app/src/test/js/youtube.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const read = name => readFileSync(new URL('../../main/assets/' + name, import.meta.url), 'utf8')
const VP9 = 'video/webm; codecs="vp9"'

const open = (options, { fps = [30, 60], store = {}, status = null, paused = false } = {}) => {
  let look = () => {}
  const went = [], refusals = []
  const v = { paused, ended: false, currentTime: 83.7, duration: 600 }
  const classList = { contains: () => false, toggle() {} }
  const player = {
    dataset: {}, classList, addEventListener() {}, getVideoData: () => ({ video_id: 'abcdefghijk', title: 'T' }), setPlaybackQualityRange() {},
    getCurrentTime: () => v.currentTime, getDuration: () => 600, getPlayerState: () => 1,
    getPlayerResponse: () => ({ playabilityStatus: status, streamingData: { adaptiveFormats: [{ mimeType: 'audio/webm' }, ...fps.map(fps => ({ mimeType: VP9, fps }))] } }),
  }
  class Document {}
  Object.defineProperties(Document.prototype, { hidden: { get: () => false, configurable: true }, visibilityState: { get: () => 'visible', configurable: true } })
  const document = Object.assign(new Document(), {
    addEventListener() {}, getElementById: id => id === 'movie_player' ? player : {}, querySelector: q => q === '#movie_player video' ? v : null, querySelectorAll: () => [],
    documentElement: { classList, style: { setProperty() {} } }, title: 'T',
  })
  const page = {
    document, Document, URL, URLSearchParams, console, addEventListener() {}, setInterval: f => { look = f }, sessionStorage: store,
    navigator: { mediaCapabilities: { decodingInfo: async () => ({ supported: true, smooth: true, powerEfficient: true }) } },
    MediaSource: class { static isTypeSupported(t) { return !t.includes('unknown') } },
    location: { href: 'https://m.youtube.com/watch?v=abcdefghijk&list=PL1', pathname: '/watch', search: '?v=abcdefghijk&list=PL1', replace: to => went.push(String(to)) },
    droid: new Proxy({}, { get: (_, name) => name === 'options' ? () => JSON.stringify({ fps60: false, ...options }) : name === 'refused' ? (...a) => refusals.push(a) : () => {} }),
  }
  page.window = page; page.top = page
  vm.runInNewContext(read('youtube.js').replace('//#include player.js', read('player.js')), page)
  return { page, v, went, refusals, store, look: () => look(), can: rate => page.MediaSource.isTypeSupported(VP9 + (rate ? '; framerate=' + rate : '')) }
}

test('60 frames a second are not to be had, 30 are', () => {
  const { can, page } = open({})
  assert.deepEqual([24, 30, 50, 60].map(can), [true, true, false, false])
  assert.equal(can(), true)
  assert.equal(page.MediaSource.isTypeSupported('video/unknown; framerate=30'), false)
})
test('the other way to ask gets the same answer', async () => {
  const ask = (page, framerate) => page.navigator.mediaCapabilities.decodingInfo({ type: 'media-source', video: { contentType: VP9, framerate } }).then(a => a.supported)
  const { page } = open({})
  assert.deepEqual([await ask(page, 30), await ask(page, 60), await ask(open({ fps60: true }).page, 60)], [true, false, true])
})
test('the setting lets 60 through, and so does a page that hears no setting', () => assert.deepEqual([true, undefined].map(fps60 => open({ fps60 }).can(60)), [true, true]))
test('changed while a video plays: the page again, at the same second and in its list', () => {
  const { page, went, look } = open({})
  look()
  page.__car.options({ fps60: true })
  look()
  assert.deepEqual(went, ['https://m.youtube.com/watch?v=abcdefghijk&list=PL1&t=83s'])
})
test('a paused video waits until it plays', () => {
  const { page, went, look, v } = open({})
  look()
  v.paused = true
  page.__car.options({ fps60: true }); look()
  assert.equal(went.length, 0)
  v.paused = false; look()
  assert.equal(went.length, 1)
})
test('changed and back again, or another setting: nothing happens', () => {
  const { page, went, look } = open({})
  page.__car.options({ fps60: true }); page.__car.options({ fps60: false }); page.__car.options({ speed: '2' }); look()
  assert.equal(went.length, 0)
})
test('a video that has nothing but 60 plays with 60, and is opened again once', () => {
  const first = open({}, { fps: [60] })
  first.look(); first.look()
  assert.equal(first.went.length, 1)
  const again = open({}, { fps: [60], store: first.store })
  again.look()
  assert.deepEqual([again.can(60), again.went.length], [true, 0])
})
test('a video that YouTube wants a login for is told once, with its reason', () => {
  const { look, refusals } = open({}, { status: { status: 'LOGIN_REQUIRED', reason: 'Sign in to confirm' }, paused: true })
  look()
  assert.equal(refusals.length, 0) // the answer may still be the last video's
  for (let i = 0; i < 9; i++) look()
  assert.deepEqual(refusals, [['abcdefghijk', true, 'Sign in to confirm']])
})
test('what plays, or only waits for a tap, is no refusal', () => {
  const tried = [{ status: { status: 'OK' }, paused: true }, { status: { status: 'LOGIN_REQUIRED' } }, { paused: true }].map(how => open({}, how))
  for (const t of tried) for (let i = 0; i < 9; i++) t.look()
  assert.deepEqual(tried.map(t => t.refusals.length), [0, 0, 0])
})
