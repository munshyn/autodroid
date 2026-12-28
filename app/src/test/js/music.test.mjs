// music.js finds the video of a song, or the song of a video, among the search's rows. Run: node --test app/src/test/js/music.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const assets = new URL('../../main/assets/', import.meta.url)
const read = name => readFileSync(new URL(name, assets), 'utf8')
const nothing = { addEventListener() {}, getElementById: () => null, querySelector: () => null, querySelectorAll: () => [] }
class Document {}
Object.defineProperties(Document.prototype, { hidden: { get: () => false, configurable: true }, visibilityState: { get: () => 'visible', configurable: true } })
const page = { document: Object.assign(new Document(), nothing), Document, setInterval() {}, setTimeout, droid: { options: () => '{}', ready() {} }, addEventListener() {}, console }
page.window = page; page.top = page
vm.runInNewContext(read('music.js').replace('//#include player.js', read('player.js')).replace('//#include lists.js', read('lists.js')), page)
const { match, found, start, lists } = page.__car

const rows = [
  { id: 'fan', title: 'Some Artist - Blue Night | Lyrics/Letra', by: 'Lyric Fan' },
  { id: 'else', title: 'Red Day (Official Video)', by: 'Some Artist' },
  { id: 'right', title: 'Some Artist - Blue Night (Official Video) (4K)', by: 'SomeArtistVEVO' },
]
test('the video of a song is the artist’s own', () => assert.equal(match(rows, 'Blue Night', 'Some Artist - Topic'), 'right'))
test('the song of a video on a label’s channel', () => assert.equal(match([{ id: 'x', title: 'Blue Night', by: 'Nobody' }, { id: 'song', title: 'Blue Night', by: 'Some Artist' }], 'Some Artist - Blue Night (Official Video)', 'Big Records'), 'song'))
test('no other song instead', () => assert.equal(match(rows, 'Green Hour', 'Some Artist'), null))
test('letters of other alphabets', () => assert.equal(match([{ id: 'ar', title: 'ليلة زرقاء', by: 'فنان' }], 'ليلة زرقاء (Official Video)', 'فنان'), 'ar'))
test('the artist of a row, with a link or without', () => {
  const row = (id, by) => ({ musicResponsiveListItemRenderer: { playlistItemData: { videoId: id }, flexColumns: [[{ text: 'Blue Night' }], by].map(runs => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs } } })) } })
  const rows = found({ contents: [row('a', [{ text: 'Some Artist' }, { text: ' • ' }, { text: '1M views' }]), { x: row('b', [{ text: 'Video' }, { text: ' • ' }, { text: 'Other', navigationEndpoint: {} }]) }] })
  assert.equal(rows.map(r => [r.id, r.title, r.by].join()).join(' '), 'a,Blue Night,Some Artist b,Blue Night,Other')
})
test('a page that is not up yet leaves a song to the app', () => assert.equal(start({ videoId: 'x' }), false))

const runs = (...parts) => ({ runs: parts.map(p => typeof p === 'string' ? { text: p } : p) })
const line = (columns, more = {}) => ({ musicResponsiveListItemRenderer: { flexColumns: columns.map(text => ({ musicResponsiveListItemFlexColumnRenderer: { text } })), ...more } })
const blue = line([runs({ text: 'Blue Night', navigationEndpoint: { watchEndpoint: { videoId: 'blue', playlistId: 'PL1', loggingContext: {} } } }), runs('Some Artist', ' • ', '3M plays', ' • ', 'Album')])
test('a list of songs: the artist alone, and the list it plays on in', () => {
  const l = lists.of({ contents: [{ musicPlaylistShelfRenderer: { contents: [blue, { continuationItemRenderer: { continuationEndpoint: { continuationCommand: { token: 'T' } } } }] } }] })
  const [song] = l.shelves[0].items
  assert.equal([song.title, song.about, song.video, song.play, l.more].join(), 'Blue Night,Some Artist,blue,{"videoId":"blue","playlistId":"PL1"},T')
})
test('an artist in a search opens, its play button does not take the tap', () => {
  const l = lists.of({ a: [{ itemSectionRenderer: { contents: [line([runs('Some Artist'), runs('Artist', ' • ', '4M')], { navigationEndpoint: { browseEndpoint: { browseId: 'UC1' } }, overlay: { playNavigationEndpoint: { watchEndpoint: { videoId: 'x' } } } })] } }, { itemSectionRenderer: { contents: [blue] } }] }, true)
  assert.equal(l.shelves.length, 1)
  assert.equal(l.shelves[0].items.map(i => i.page || i.video).join(), '{"browseId":"UC1"},blue')
})
test('a song that is not to be had is left out', () => assert.equal(lists.of({ musicShelfRenderer: { contents: [line([runs('Gone')], { musicItemRendererDisplayPolicy: 'MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT' })] } }).shelves.length, 0))
test('an album gives its songs its cover and its artist', () => {
  const l = lists.of([{ musicResponsiveHeaderRenderer: { title: runs('Record'), subtitle: runs('Album', ' • ', '2020'), straplineTextOne: runs('Some Artist'), thumbnail: { thumbnails: [{ url: 'u', width: 500 }] }, buttons: [{ musicPlayButtonRenderer: { playNavigationEndpoint: { watchEndpoint: { playlistId: 'OL' } } } }] } }, { musicShelfRenderer: { contents: [line([runs({ text: 'One', navigationEndpoint: { watchEndpoint: { videoId: 'a' } } }), runs('')])] } }])
  assert.equal([l.title, l.play, l.shelves[0].items[0].art, l.shelves[0].items[0].by].join(), 'Record,{"playlistId":"OL"},u,Some Artist')
})
// A page on which songs play, each with its video found by a search: 'a' has 'A', 'b' has 'B'.
const pageWith = async () => {
  let look = () => {}
  const went = [], modes = { showsVideo: false, named: true }, id = { now: 'a' }
  const title = { a: 'Blue Night', A: 'Blue Night', b: 'Red Day' }
  const player = { classList: { contains: () => false }, getVideoData: () => ({ video_id: id.now, title: modes.named ? title[id.now] : '', author: 'Some Artist' }), getPlayerState: () => 1, getCurrentTime: () => 1, getDuration: () => 9, playVideo() {} }
  // As the real page: first the new one's id, then its title, then the video's view.
  const arrives = async to => { id.now = to; modes.named = false; look(); await wait(20); modes.named = true; look(); await wait(20); modes.showsVideo = to === 'A'; look() }
  const app = { dispatchEvent: e => { const to = e.detail.endpoint.watchEndpoint.videoId; went.push(to); setTimeout(() => arrives(to), 30) } }
  const row = (id, title) => ({ musicResponsiveListItemRenderer: { playlistItemData: { videoId: id }, flexColumns: [title, 'Some Artist'].map(text => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text }] } } })) } })
  const one = { 'ytmusic-app': app, 'ytmusic-app-layout': { hasAttribute: () => true } }
  const doc = Object.assign(new Document(), nothing, {
    documentElement: { classList: { toggle() {} } }, cookie: '', getElementById: n => n === 'movie_player' ? player : n === 'car-css' ? {} : null,
    querySelector: s => s === 'ytmusic-player-page[video-mode]' ? modes.showsVideo ? {} : null : one[s] || null,
  })
  const page = {
    document: doc, Document, setInterval: f => { look = f }, setTimeout: (f, ms) => { const t = setTimeout(f, ms); if (ms > 1000) t.unref(); return t }, clearTimeout, addEventListener() {}, console, CustomEvent: class { constructor(type, o) { this.detail = o.detail } }, crypto, TextEncoder, location: { origin: '' },
    ytcfg: { get: () => ({}) }, droid: new Proxy({}, { get: (_, n) => n === 'options' ? () => '{}' : () => {} }),
    fetch: async (_, o) => { await wait(20); const video = JSON.parse(o.body).params?.startsWith('EgWKAQIQ'); return { ok: true, status: 200, json: async () => row(video ? 'A' : 'a', 'Blue Night') } },
  }
  page.window = page; page.top = page
  vm.runInNewContext(read('music.js').replace('//#include player.js', read('player.js')).replace('//#include lists.js', read('lists.js')), page)
  return { car: page.__car, went, id, arrives }
}
const wait = ms => new Promise(r => setTimeout(r, ms))
test('a song turns into its video and back', async () => {
  const p = await pageWith()
  p.car.turn(true); await wait(140)
  assert.equal(p.id.now, 'A')
  p.car.turn(false); await wait(140)
  assert.equal(p.id.now, 'a')
})
test('the next song is not taken back by a switch that was still searching', async () => {
  const p = await pageWith()
  p.car.turn(true); p.car.next(); await wait(5); p.arrives('b'); await wait(140)
  assert.equal(p.id.now + p.went.join(), 'b')
})
test('video, then song again while it searches: the song stays', async () => {
  const p = await pageWith()
  p.car.turn(true); await wait(5); p.car.turn(false); await wait(120)
  assert.equal(p.id.now, 'a')
})
for (const ms of [35, 60, 80, 110]) test('video, then song again while the video comes up: the song comes back, ' + ms, async () => {
  const p = await pageWith()
  p.car.turn(true); await wait(ms); assert.equal(p.went.join(), 'A'); p.car.turn(false); await wait(250)
  assert.equal(p.id.now, 'a')
})

// Signed in, YouTube refuses the lyrics' request, which is that of its Android app. `refuses` says for whom.
const wordsFor = async (refuses, none = false) => {
  const asked = [], told = []
  let look = () => {}
  const player = { classList: { contains: () => false }, getVideoData: () => ({ video_id: 'a', title: 'Blue Night', author: 'Some Artist' }), getPlayerState: () => 1, getCurrentTime: () => 1, getDuration: () => 9 }
  const page = {
    document: Object.assign(new Document(), nothing, { documentElement: { classList: { toggle() {} } }, cookie: 'SAPISID=x/y', getElementById: n => n === 'movie_player' ? player : n === 'car-css' ? {} : null }),
    Document, setInterval: f => { look = f }, setTimeout: (f, ms) => { const t = setTimeout(f, ms); if (ms > 1000) t.unref(); return t }, clearTimeout, addEventListener() {}, console, crypto, TextEncoder, location: { origin: '' },
    ytcfg: { get: () => ({ client: {} }) }, droid: new Proxy({}, { get: (_, n) => n === 'options' ? () => '{}' : n === 'words' ? (id, json) => told.push(json) : () => {} }),
    fetch: async (url, o) => {
      const own = !!o.headers.authorization, words = url.includes('browse')
      if (words) asked.push((own ? 'account' : 'stranger') + ' ' + o.credentials)
      if (words && refuses(own)) return { ok: false, status: 400 }
      return { ok: true, status: 200, json: async () => words && none ? {} : words ? { timedLyricsData: [{ cueRange: { startTimeMilliseconds: '1200' }, lyricLine: own ? 'mine' : 'theirs' }] } : { browseId: 'MPLYt_1' } }
    },
  }
  page.window = page; page.top = page
  vm.runInNewContext(read('music.js').replace('//#include player.js', read('player.js')).replace('//#include lists.js', read('lists.js')), page)
  look(); await wait(60)
  return { asked: asked.join(), told: told.at(-1) }
}
test('lyrics are asked for without the account, which has them refused', async () => assert.deepEqual(await wordsFor(own => own), { asked: 'stranger omit', told: '[[1200,"theirs"]]' }))
test('lyrics that only the account gets', async () => assert.equal((await wordsFor(own => !own)).told, '[[1200,"mine"]]'))
test('a song without lyrics is not asked about again because the account is refused', async () => { const r = await wordsFor(own => own, true); assert.equal(r.told + ' ' + r.asked, '[] stranger omit,account same-origin') })
