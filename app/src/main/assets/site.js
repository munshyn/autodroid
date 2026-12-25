// Any other website in the car, in each of its frames: a site's player often is a page of another one. The app hears what the largest video
// does, and works it with `carSite`, which takes and gives text only.
(() => {
  const above = location.ancestorOrigins, whole = above.length ? above[above.length - 1] : location.origin
  if (!window.carSite || /^https:\/\/([\w-]+\.)*youtube\.com$/.test(whole) || !/^https?:$/.test(location.protocol)) return
  const frame = Math.random().toString(36).slice(2)
  const playing = v => !v.paused && !v.ended
  const size = v => { const r = v.getBoundingClientRect(); return r.width * r.height }
  // Small ones without sound are decoration.
  const real = v => size(v) > innerWidth * innerHeight / (v.muted ? 4 : 50)
  const rank = v => (playing(v) ? 2e9 : 0) + (v.muted ? 0 : 1e9) + size(v)
  // Parts of a page may be closed to the rest of it: they are noted as they are made.
  const roots = [document]
  const attach = Element.prototype.attachShadow
  Element.prototype.attachShadow = function (how) { const root = attach.call(this, how); roots.push(root); listen(root); return root }
  const inPage = root => root === document || root.host.isConnected
  const video = () => roots.filter(inPage).flatMap(root => [...root.querySelectorAll('video')]).filter(real).sort((a, b) => rank(b) - rank(a))[0]

  let said = ''
  const look = () => {
    const v = video()
    if (!v && !said) return
    const m = navigator.mediaSession?.metadata
    const now = v ? {
      frame, video: true, on: playing(v), at: v.currentTime || 0, length: isFinite(v.duration) ? v.duration : 0, rate: v.playbackRate, title: m?.title || (above.length ? '' : document.title),
      art: m?.artwork?.at(-1)?.src || v.poster || document.querySelector('meta[property="og:image"]')?.content || '',
    } : { frame, video: false }
    const text = JSON.stringify(now)
    // While it plays the app wants to hear of it, or it takes the frame for gone.
    if (text !== said || now.on) carSite.postMessage(text)
    said = v ? text : ''
  }
  setInterval(look, 500)

  // A video that somebody has started gets the whole screen, once: who leaves that wants the page.
  const filled = new WeakSet()
  const fill = v => {
    if (!options.fullscreen || filled.has(v) || v.muted || !playing(v) || v !== video() || document.fullscreenElement || !navigator.userActivation?.isActive || v.duration < 20) return
    filled.add(v)
    v.requestFullscreen?.().catch(() => {})
  }
  function listen(root) {
    for (const event of ['play', 'playing', 'volumechange', 'pause', 'ended', 'seeked', 'loadedmetadata']) {
      root.addEventListener(event, e => { if (e.target.tagName === 'VIDEO') { fill(e.target); look() } }, true)
    }
  }
  listen(document)

  const options = { fullscreen: true }
  const by = (v, s) => { v.currentTime = Math.min(Math.max(0, v.currentTime + s), v.duration || Infinity) }
  const can = {
    options: (v, news) => { options.fullscreen = news },
    play: v => { v?.play() },
    pause: v => { v?.pause() },
    toggle: v => { v && (v.paused ? v.play() : v.pause()) },
    to: (v, s) => { if (v) v.currentTime = s },
    by: (v, s) => { if (v) by(v, s) },
    previous: v => { if (v) v.currentTime = 0 },
  }
  carSite.onmessage = e => { const [, what, value] = /^(\w+)\((.*)\)$/.exec(e.data) || []; if (Object.hasOwn(can, what || '')) { can[what](video(), value ? JSON.parse(value) : undefined); look() } }
  carSite.postMessage(JSON.stringify({ frame, hello: true }))
})()
