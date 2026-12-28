// What the car's scripts for YouTube (youtube.js) and YouTube Music (music.js) share: the app's settings, reports that
// go out only when they say something new, and the player's buttons. The app is `droid`, its handle on the page `__car`.
const options = { background: true, skipAds: true, fullscreen: true, autoplay: true, captions: false, quality: 'medium', speed: '1', aspect: 'cover', songs: 'song' }
try { Object.assign(options, JSON.parse(droid.options())) } catch {}

const player = () => document.getElementById('movie_player')
const video = () => document.querySelector('#movie_player video')
const playing = v => !!v && !v.paused && !v.ended
const about = p => p?.getVideoData?.() || {}

const said = {}
const tell = (what, ...news) => {
  const key = news.join('\n')
  if (said[what] === key) return
  said[what] = key
  droid[what](...news)
}

// The page believes that somebody looks at it, or YouTube pauses when another app comes to the front.
const shows = name => {
  const real = Object.getOwnPropertyDescriptor(Document.prototype, name).get
  return { get: () => options.background ? (name === 'hidden' ? false : 'visible') : real.call(document) }
}
Object.defineProperties(document, { hidden: shows('hidden'), visibilityState: shows('visibilityState') })
window.addEventListener('visibilitychange', e => { if (options.background) e.stopImmediatePropagation() }, true)

// An ad that is there all the same: to its end, and past the button that some have.
const skipAd = v => {
  if (!options.skipAds) return
  if (v && isFinite(v.duration) && v.currentTime < v.duration - 0.1) v.currentTime = v.duration
  document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern')?.click()
}

const dress = css => {
  const add = () => {
    if (document.getElementById('car-css') || !document.documentElement) return
    const style = document.createElement('style')
    style.id = 'car-css'
    style.textContent = css
    document.documentElement.append(style)
  }
  add()
  document.addEventListener('DOMContentLoaded', add)
}

// Looks at the page twice a second, and at once when something happens to its video.
const follow = look => {
  const now = () => { try { look() } catch (e) { console.warn('car', e) } }
  setInterval(now, 500)
  for (const event of ['play', 'pause', 'ended', 'seeked', 'loadedmetadata', 'ratechange']) {
    document.addEventListener(event, e => { if (e.target.closest?.('#movie_player')) now() }, true)
  }
}

const buttons = {
  play: () => { video()?.play() },
  pause: () => { video()?.pause() },
  toggle: () => { const v = video(); v && (v.paused ? v.play() : v.pause()) },
  to: seconds => { const v = video(); if (v) v.currentTime = seconds },
  by: seconds => { const v = video(); if (v) v.currentTime = Math.min(Math.max(0, v.currentTime + seconds), v.duration || Infinity) },
}
