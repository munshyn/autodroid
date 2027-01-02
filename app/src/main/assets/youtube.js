// YouTube's mobile site in the car: the video fills the screen, starts as the settings say, and the app hears what plays.
(() => {
  if (window !== top || window.__car) return
  //#include player.js
  dress('{{css}}')
  const root = () => document.documentElement
  const onWatch = () => location.pathname === '/watch'
  const asked = () => new URLSearchParams(location.search).get('v')
  // Previous and next of the player, in this order. They stay in the page while the style hides them.
  const steps = () => [...document.querySelectorAll('.player-middle-controls-prev-next-button')]
  const leads = button => !!button && !button.classList.contains('icon-disable')

  // 60 pictures a second are twice the work, and a car shows about half of them: YouTube hears that this phone can't, unless the setting
  // wants them or the video has nothing else. It asks once per page, so a change needs the page again.
  const fps60 = options.fps60, fast = fps60 || window.sessionStorage?.car60 === asked()
  if (!fast) {
    const { isTypeSupported } = MediaSource, media = navigator.mediaCapabilities, ask = media?.decodingInfo
    MediaSource.isTypeSupported = type => !(/framerate=(\d+)/.exec(type)?.[1] > 30) && isTypeSupported.call(MediaSource, type)
    if (ask) media.decodingInfo = what => ask.call(media, what).then(can => what.video?.framerate > 30 ? { ...can, supported: false, smooth: false, powerEfficient: false } : can)
  }
  const only60 = p => {
    const rates = (p.getPlayerResponse?.()?.streamingData?.adaptiveFormats || []).filter(f => f.mimeType?.startsWith('video/')).map(f => f.fps)
    return rates.length > 0 && rates.every(fps => fps > 30)
  }
  const again = (p, ad) => {
    const to = new URL(location.href)
    if (p && !ad && onWatch() && !about(p).isLive) to.searchParams.set('t', Math.floor(p.getCurrentTime()) + 's')
    location.replace(to.href)
  }

  const quality = p => p?.setPlaybackQualityRange?.(options.quality, options.quality)
  let speedSet = 0
  const speed = p => { speedSet = Date.now(); p?.setPlaybackRate?.(+options.speed) }
  const captions = p => p?.[options.captions ? 'loadModule' : 'unloadModule']?.('captions')

  // A quality from the player's own menu becomes the setting. YouTube changes it by itself too, so only right after such a tap.
  let menuTap = 0
  document.addEventListener('click', e => {
    if (/^\s*\d{3,4}p/.test(e.target.closest?.('[role=menuitem]')?.textContent || '')) menuTap = Date.now()
  }, true)

  let ready = '' // the video that has the settings
  const start = (p, id) => {
    ready = id
    quality(p); speed(p); captions(p)
    if (p.__car) return
    p.__car = true
    p.addEventListener('onPlaybackQualityChange', q => {
      if (Date.now() - menuTap < 3000 && options.quality !== 'auto') { options.quality = q; droid.keep('quality', q) }
    })
    p.addEventListener('onPlaybackRateChange', rate => {
      // Not our own change, nor the player's return to 1 between two videos.
      if (Date.now() - speedSet > 2000 && about(p).video_id === ready) { options.speed = String(rate); droid.keep('speed', String(rate)) }
    })
  }

  const describe = id => {
    const m = navigator.mediaSession?.metadata, title = m?.title || document.title.replace(/ - YouTube$/, '')
    if (title && title !== 'YouTube') tell('about', title, m?.artist || about(player()).author || '', m?.artwork?.at(-1)?.src || (id ? 'https://i.ytimg.com/vi/' + id + '/hqdefault.jpg' : ''))
  }

  // The title above the player's time, as large as fits in one line.
  const headline = data => {
    const corner = document.querySelector('.player-controls-bottom-left')
    if (!corner) return
    let box = corner.querySelector('.car-title')
    if (!box) {
      box = document.createElement('div')
      box.className = 'car-title'
      for (let i = 0; i < 2; i++) box.append(Object.assign(document.createElement('div'), { dir: 'auto' }))
      corner.append(box)
    }
    box.hidden = !data?.title
    if (box.hidden) return
    const [title, channel] = box.children, key = [data.title, data.author, corner.clientWidth].join('\n')
    if (box.__key === key) return
    if (corner.clientWidth) box.__key = key
    title.textContent = data.title
    channel.textContent = data.author || ''
    for (let size = 20; size >= 14; size--) {
      title.style.fontSize = size + 'px'
      if (title.scrollWidth <= title.clientWidth) break
    }
  }

  let was = null, path = '', unmuteOf = '', unmutes = 0, next = null
  follow(() => {
    // The page of a short only offers YouTube's app; as a video it plays.
    const short = /^\/shorts\/([\w-]{11})/.exec(location.pathname)
    if (short) return location.replace('/watch?v=' + short[1])

    const p = player(), v = video(), data = about(p), id = asked(), watch = onWatch(), on = playing(v)
    if (location.pathname !== path) { path = location.pathname; delete said.about }
    if (on !== was) { was = on; delete said.about; droid.playing(on) }
    if (on && data.video_id && data.video_id !== ready && p.setPlaybackQualityRange) start(p, data.video_id)
    if (on || p?.dataset.kind === 'photo') describe(id)

    const html = root().classList
    html.toggle('car-watch', watch && options.fullscreen)
    html.toggle('car-noads', options.skipAds)
    if (fps60 !== options.fps60 && (on || !watch)) return again(p, p?.classList.contains('ad-showing'))
    if (!p) return tell('around', false, false)
    if (watch) refusal(p, on)

    // YouTube's own autoplay switch, where the page has one, follows the setting.
    const auto = document.querySelector('.ytwAutonavToggleButtonHost')
    if (auto && (auto.getAttribute('aria-pressed') === 'true') !== options.autoplay && next !== options.autoplay) { next = options.autoplay; auto.click() } else if (!auto) next = null

    const ended = watch && p.getPlayerState?.() === 0
    if (ended || said.ended !== false) { said.ended = ended; droid.ended(ended, data.video_id || '') }
    const [back, forth] = steps()
    tell('around', leads(back), leads(forth))

    const ad = p.classList.contains('ad-showing'), own = !!id && data.video_id === id
    headline(!ad && own ? data : null)
    if (ad) skipAd(v)
    // YouTube turns captions on by itself, after ads or a jump.
    else if (!options.captions && p.getOption?.('captions', 'track')?.languageCode) p.unloadModule('captions')
    if (!own) return
    if (!fast && sessionStorage.car60 !== id && only60(p)) { sessionStorage.car60 = id; return again(p, ad) }
    // It also starts muted what nobody tapped here: undone for the first seconds, later it is somebody's wish.
    if (on && p.isMuted) {
      if (unmuteOf !== id) { unmuteOf = id; unmutes = 10 }
      if (unmutes-- > 0 && p.isMuted()) p.unMute()
    }
    tell('time', id, Math.floor(p.getCurrentTime()), Math.floor(p.getDuration() || 0), p.getPlaybackRate?.() || 1)
  })

  const box = e => { const r = e?.getBoundingClientRect(); return r ? [r.left, r.top, r.right, r.bottom] : null }
  window.__car = {
    ...buttons,
    // A mix is no list to the player, whose own next leaves it: the page's button stays in it.
    next: () => { const b = steps().at(-1); location.search.includes('list=') && leads(b) ? b.click() : player()?.nextVideo?.() },
    // To the start of the video if there is none before it.
    previous: () => { leads(steps()[0]) ? player()?.previousVideo?.() : buttons.to(0) },
    options: news => {
      const old = { ...options }
      Object.assign(options, news)
      const p = player(), changed = key => old[key] !== options[key]
      if (changed('quality')) quality(p)
      if (changed('speed')) speed(p)
      if (changed('captions')) captions(p)
      root()?.style.setProperty('--car-fit', options.aspect)
      root()?.classList.toggle('car-strips', !!options.strips)
    },
    strips: on => { __car.options({ strips: on }) },
    tracks: () => {
      const p = player(), all = p?.getAvailableAudioTracks?.() || [], current = String(p?.getAudioTrack?.())
      const rank = t => String(t) === current ? 0 : Object.values(t).some(x => x?.isDefault === true) ? 1 : 2 // the one that plays, then the original
      return all.length < 2 ? [] : [...all].sort((a, b) => rank(a) - rank(b)).map(String)
    },
    track: name => { const p = player(), t = p?.getAvailableAudioTracks?.().find(t => String(t) === name); if (t) p.setAudioTrack(t) },
    list: () => { const d = document.querySelector('ytm-playlist-engagement-panel')?.data; return d?.contents ? { id: d.playlistId, title: d.title, rows: d.contents } : null },
    // Where the player and its progress bar are, and the time, for a finger on the car's screen.
    place: () => {
      const v = video(), bar = document.querySelector('.ytPlayerProgressBarDragContainer')
      return { player: box(player()), bar: bar && getComputedStyle(bar).visibility === 'visible' ? box(bar) : null, length: v && isFinite(v.duration) ? v.duration : 0, at: v?.currentTime || 0 }
    },
    // The start page's rows, for a scroll that stops at one: their tops, how far the page is and how far it goes.
    rows: () => {
      if (location.pathname !== '/') return null
      const at = window.scrollY, tops = [...document.querySelectorAll('ytm-rich-item-renderer,ytm-rich-section-renderer')]
        .map(e => e.getBoundingClientRect()).filter(r => r.height > 0).map(r => Math.round(r.top + at))
      return { at, end: document.scrollingElement.scrollHeight - innerHeight, tops: [...new Set(tops)] }
    },
    chips: by => { document.querySelector('.chip-bar-contents')?.scrollBy(by, 0) },
  }
  __car.options({})
  document.addEventListener('DOMContentLoaded', () => __car.options({}))
})()
